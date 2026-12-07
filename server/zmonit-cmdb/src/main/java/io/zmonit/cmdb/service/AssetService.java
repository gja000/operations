package io.zmonit.cmdb.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.AuthService;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.dto.Dtos.AssetUpsertRequest;
import io.zmonit.cmdb.dto.Dtos.AssetView;
import io.zmonit.cmdb.dto.Dtos.ChangeView;
import io.zmonit.cmdb.dto.Dtos.MetaView;
import io.zmonit.cmdb.dto.Dtos.PageResult;
import io.zmonit.cmdb.dto.Dtos.RelationView;
import io.zmonit.cmdb.dto.Dtos.VersionView;
import io.zmonit.cmdb.repo.AssetRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * CMDB 业务服务（FR-OM-18/19/20）。
 *
 * <p>关键约束：</p>
 * <ul>
 *   <li>IR-10：所有读写都做「权限码 + 数据范围」双条件校验；</li>
 *   <li>FR-OM-20：任何变更写 cmdb_ci_change 与 cmdb_ci_version，可追溯；</li>
 *   <li>FR-CE-03：locked_fields 中的字段为人工维护，探针回写与接口更新都不得覆盖；</li>
 *   <li>IR-09：更新以 version 做乐观锁，避免并发覆盖。</li>
 * </ul>
 */
@Service
public class AssetService {

    private static final Logger log = LoggerFactory.getLogger(AssetService.class);

    /**
     * 可保护字段集合。库中以列名下划线形式存放（如 owner_user_id），代码中以归一化形式比较，
     * 两种写法都识别，避免因命名风格差异导致保护失效。
     */
    private static final Set<String> PROTECTABLE =
            Set.of("name", "model", "ip", "owneruserid", "deptid", "bizid", "idcid");

    private static String normalize(String field) {
        return field.trim().toLowerCase().replace("_", "");
    }

    private final AssetRepository repo;
    private final AuthService authService;
    private final ObjectMapper objectMapper;

    public AssetService(AssetRepository repo, AuthService authService, ObjectMapper objectMapper) {
        this.repo = repo;
        this.authService = authService;
        this.objectMapper = objectMapper;
    }

    public PageResult<AssetView> search(CurrentUser user, AssetRepository.Query query) {
        requirePermission(user, "cmdb:view");
        requireScope(user);
        long total = repo.count(query, user);
        List<AssetView> list = total == 0 ? List.of() : repo.page(query, user);
        return new PageResult<>(total, query.pageNo(), query.pageSize(), list);
    }

    public AssetView get(CurrentUser user, String ciNo) {
        requirePermission(user, "cmdb:view");
        AssetView view = mustFind(ciNo);
        checkScope(user, view);
        return view;
    }

    @Transactional
    public AssetView create(CurrentUser user, AssetUpsertRequest request) {
        requirePermission(user, "cmdb:write");
        if (repo.findByCiNo(request.ciNo()).isPresent()) {
            throw ApiException.conflict("资产编号已存在：" + request.ciNo());
        }
        long id = repo.insert(request);
        AssetView created = repo.findByCiNo(request.ciNo())
                .orElseThrow(() -> new IllegalStateException("insert failed"));
        repo.insertChange(id, "CREATE", null, toJson(created), user.id(), "手工/接口创建资产");
        repo.insertVersion(id, created.version(), toJson(created), user.id());
        log.info("asset created, ciNo={}, operator={}", created.ciNo(), user.username());
        return created;
    }

    @Transactional
    public AssetView update(CurrentUser user, String ciNo, AssetUpsertRequest request) {
        requirePermission(user, "cmdb:write");
        AssetView before = mustFind(ciNo);
        checkScope(user, before);

        AssetUpsertRequest effective = mergeWithBefore(before, request);
        int updated = repo.update(before.id(), effective, before.version());
        if (updated == 0) {
            throw ApiException.conflict("资产已被他人修改，请刷新后重试（乐观锁 version=" + before.version() + "）");
        }
        AssetView after = mustFind(ciNo);
        repo.insertChange(before.id(), "UPDATE", toJson(before), toJson(after), user.id(), "更新资产属性");
        repo.insertVersion(before.id(), after.version(), toJson(after), user.id());
        log.info("asset updated, ciNo={}, version {}->{}, operator={}", ciNo, before.version(), after.version(), user.username());
        return after;
    }

    @Transactional
    public void delete(CurrentUser user, String ciNo) {
        requirePermission(user, "cmdb:write");
        AssetView before = mustFind(ciNo);
        checkScope(user, before);
        repo.deleteById(before.id());
        repo.insertChange(before.id(), "DELETE", toJson(before), null, user.id(), "删除资产（含关系与扩展属性）");
        log.info("asset deleted, ciNo={}, operator={}", ciNo, user.username());
    }

    public List<RelationView> relations(CurrentUser user, String ciNo, String direction) {
        requirePermission(user, "cmdb:view");
        AssetView view = mustFind(ciNo);
        checkScope(user, view);
        return "reverse".equalsIgnoreCase(direction) ? repo.reverseRelations(view.id()) : repo.forwardRelations(view.id());
    }

    /**
     * 变更追溯（FR-OM-20）：谁能看某资产，才能看它的变更与历史版本。
     *
     * <p>只读主存两张追加表，不提供修改/删除入口——追溯记录被改过就不再是证据。</p>
     */
    public List<ChangeView> changes(CurrentUser user, String ciNo, int limit) {
        requirePermission(user, "cmdb:view");
        AssetView view = mustFind(ciNo);
        checkScope(user, view);
        return repo.changes(view.id(), clampLimit(limit));
    }

    public List<VersionView> versions(CurrentUser user, String ciNo, int limit) {
        requirePermission(user, "cmdb:view");
        AssetView view = mustFind(ciNo);
        checkScope(user, view);
        return repo.versions(view.id(), clampLimit(limit));
    }

    /** 单次最多 200 条：追溯是分页看历史，不是导全表 */
    private int clampLimit(int limit) {
        if (limit <= 0) {
            return 50;
        }
        return Math.min(limit, 200);
    }

    public MetaView meta(CurrentUser user) {
        requirePermission(user, "cmdb:view");
        return new MetaView(repo.departments(), repo.idcs(), repo.bizs(),
                List.of("APPLICATION", "HOST", "DATABASE", "MIDDLEWARE", "NETWORK", "STORAGE", "OTHER"),
                List.of("RUNNING", "ALERT", "OFFLINE", "MAINTENANCE"));
    }

    public Map<String, Object> describeMe(CurrentUser user) {
        return authService.describe(user);
    }

    private AssetView mustFind(String ciNo) {
        return repo.findByCiNo(ciNo).orElseThrow(() -> ApiException.notFound("资产不存在：" + ciNo));
    }

    private void requirePermission(CurrentUser user, String code) {
        if (!user.hasPermission(code)) {
            throw ApiException.forbidden("缺少权限：" + code);
        }
    }

    private void requireScope(CurrentUser user) {
        if (!user.hasAnyScope()) {
            throw ApiException.forbidden("当前用户未被授予任何数据可见范围");
        }
    }

    /** 单条数据范围判定：与列表过滤口径保持一致。 */
    private void checkScope(CurrentUser user, AssetView view) {
        if (user.superAdmin()) {
            return;
        }
        boolean deptOk = view.deptId() != null && user.scopeDeptIds().contains(view.deptId());
        boolean bizOk = view.bizId() != null && user.scopeBizIds().contains(view.bizId());
        boolean idcOk = view.idcId() != null && user.scopeIdcIds().contains(view.idcId());
        if (!deptOk && !bizOk && !idcOk) {
            throw ApiException.forbidden("越权访问：资产不在授权范围内");
        }
    }

    /**
     * 更新前合并：①请求中未提供的字段沿用原值（避免 NOT NULL 列被置空）；
     * ②locked_fields 中的字段强制保留原值，探针回写与接口更新都不得覆盖人工维护值（FR-CE-03）。
     */
    private AssetUpsertRequest mergeWithBefore(AssetView before, AssetUpsertRequest request) {
        Set<String> locked = before.lockedFields() == null || before.lockedFields().isBlank()
                ? Set.of()
                : java.util.Arrays.stream(before.lockedFields().split(","))
                .map(AssetService::normalize).filter(PROTECTABLE::contains).collect(Collectors.toSet());

        return new AssetUpsertRequest(
                before.ciNo(),
                request.ciType() == null ? before.ciType() : request.ciType(),
                locked.contains("name") ? before.name() : keepString(request.name(), before.name()),
                locked.contains("model") ? before.model() : keepString(request.model(), before.model()),
                locked.contains("ip") ? before.ip() : keepString(request.ip(), before.ip()),
                keepString(request.sn(), before.sn()),
                keepString(request.osType(), before.osType()),
                locked.contains("deptid") ? before.deptId() : keepLong(request.deptId(), before.deptId()),
                locked.contains("bizid") ? before.bizId() : keepLong(request.bizId(), before.bizId()),
                locked.contains("idcid") ? before.idcId() : keepLong(request.idcId(), before.idcId()),
                locked.contains("owneruserid") ? before.ownerUserId() : keepLong(request.ownerUserId(), before.ownerUserId()),
                request.level() == null ? before.level() : request.level(),
                request.status() == null ? before.status() : request.status(),
                request.healthScore() == null ? before.healthScore() : request.healthScore(),
                request.source() == null ? before.source() : request.source(),
                request.lockedFields() == null ? before.lockedFields() : request.lockedFields());
    }

    private static String keepString(String incoming, String current) {
        return incoming == null ? (current == null ? "" : current) : incoming;
    }

    private static Long keepLong(Long incoming, Long current) {
        return incoming == null ? (current == null ? 0L : current) : incoming;
    }

    private String toJson(Object value) {
        try {
            return value == null ? null : objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化快照失败", e);
        }
    }
}
