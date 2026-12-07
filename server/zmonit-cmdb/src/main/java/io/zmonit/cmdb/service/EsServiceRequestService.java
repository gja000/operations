package io.zmonit.cmdb.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.EsProperties;
import io.zmonit.cmdb.repo.EsPortalRepository;
import io.zmonit.cmdb.repo.EsPortalRepository.CatalogRow;
import io.zmonit.cmdb.repo.EsPortalRepository.RequestRow;
import io.zmonit.cmdb.repo.TicketWorkflowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 员工服务申请与审批（FR-ES-04~06）。
 *
 * <p>与工单的关系（IR-04 / IR-06）：</p>
 * <ol>
 *   <li>申请单有自己的生命周期（APPROVING → APPROVED / REJECTED / CANCELED），
 *       与工单状态解耦，只通过 {@code ticket_no} 关联展示；</li>
 *   <li>审批通过后才建工单——「未审批不得执行」在数据层就成立，而不是靠界面约束；</li>
 *   <li>审批意见必填并落 {@code es_service_approval}，审批人只能是提交时指定的审批人或超管。</li>
 * </ol>
 */
@Service
public class EsServiceRequestService {

    private static final DateTimeFormatter NO_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final EsPortalRepository esRepository;
    private final TicketWorkflowRepository ticketRepository;
    private final TicketIntakeService intakeService;
    private final AuditService auditService;
    private final EsProperties props;
    private final ObjectMapper objectMapper;

    public EsServiceRequestService(EsPortalRepository esRepository,
                                   TicketWorkflowRepository ticketRepository,
                                   TicketIntakeService intakeService,
                                   AuditService auditService,
                                   EsProperties props,
                                   ObjectMapper objectMapper) {
        this.esRepository = esRepository;
        this.ticketRepository = ticketRepository;
        this.intakeService = intakeService;
        this.auditService = auditService;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    public record SubmitRequest(String catalogCode, Long approverId, Map<String, String> form) {
    }

    public record RequestView(RequestRow request, String catalogName, String statusLabel,
                              List<Map<String, Object>> approvals) {
    }

    public List<CatalogRow> catalogs(CurrentUser user) {
        requireEmployee(user);
        return esRepository.catalogs();
    }

    public List<EsPortalRepository.ApproverRow> approvers(CurrentUser user) {
        requireEmployee(user);
        return esRepository.approverCandidates();
    }

    /** 提交服务申请：需审批则停在 APPROVING，免审目录直接建工单 */
    @Transactional
    public RequestView submit(CurrentUser user, SubmitRequest req) {
        requireEmployee(user);
        if (req == null || req.catalogCode() == null || req.catalogCode().isBlank()) {
            throw ApiException.badRequest("请选择服务目录");
        }
        CatalogRow catalog = esRepository.catalog(req.catalogCode().trim())
                .orElseThrow(() -> ApiException.badRequest("服务目录不存在或已停用：" + req.catalogCode()));

        Map<String, String> form = validateForm(catalog, req.form());

        long approverId = 0L;
        String approverName = "";
        if (catalog.needApproval()) {
            if (req.approverId() == null) {
                throw ApiException.badRequest("该服务需要审批，请指定审批人");
            }
            final long wanted = req.approverId();
            approverName = esRepository.approverCandidates().stream()
                    .filter(a -> a.userId() == wanted)
                    .map(EsPortalRepository.ApproverRow::displayName)
                    .findFirst()
                    .orElseThrow(() -> ApiException.badRequest(
                            "审批人不存在或无审批权限：" + wanted));
            approverId = wanted;
        }

        LocalDateTime now = TicketWorkflowRepository.now();
        String requestNo = "SR" + now.format(NO_FORMAT) + "-"
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
        String formJson = toJson(form);

        String ticketNo = "";
        String status = catalog.needApproval() ? "APPROVING" : "APPROVED";
        if (!catalog.needApproval()) {
            // 免审目录：申请即执行，仍走统一建单入口（IR-06）
            ticketNo = createTicketFor(user, catalog, requestNo, form);
        }

        esRepository.insertRequest(new RequestRow(0L, requestNo, catalog.code(), user.id(),
                user.displayName(), user.deptId(), formJson, status, approverId, approverName,
                ticketNo, now, catalog.needApproval() ? null : now));

        auditService.ok(user, AuditService.Action.SERVICE_REQUEST, "SERVICE_REQUEST", requestNo,
                "提交服务申请：" + catalog.name() + (catalog.needApproval() ? "（待审批）" : "（免审）"));

        return view(esRepository.findRequest(requestNo).orElseThrow());
    }

    /**
     * 按目录表单模板校验提交内容（FR-ES-05）。
     *
     * <p>必填缺失与未定义字段都直接拒绝：模板是申请单的契约，
     * 允许写未定义字段会让审批人看到模板外的内容，后续统计也无法对齐。</p>
     */
    private Map<String, String> validateForm(CatalogRow catalog, Map<String, String> submitted) {
        Map<String, String> input = submitted == null ? Map.of() : submitted;
        if (catalog.formJson() == null || catalog.formJson().isBlank()) {
            // 未配置模板的目录保持兼容：只做去空白与长度保护
            Map<String, String> out = new LinkedHashMap<>();
            input.forEach((k, v) -> {
                if (v != null && !v.isBlank()) {
                    out.put(k, v.trim());
                }
            });
            return out;
        }

        Map<String, String> out = new LinkedHashMap<>();
        try {
            JsonNode defs = objectMapper.readTree(catalog.formJson());
            Set<String> defined = new HashSet<>();
            for (JsonNode def : defs) {
                String name = def.path("name").asText("");
                if (name.isEmpty()) {
                    continue;
                }
                defined.add(name);
                String label = def.path("label").asText(name);
                String value = input.get(name);
                if ((value == null || value.isBlank()) && def.path("required").asBoolean(false)) {
                    throw ApiException.badRequest("请填写「" + label + "」");
                }
                if (value != null && !value.isBlank()) {
                    if (value.length() > 200) {
                        throw ApiException.badRequest("「" + label + "」内容过长（上限 200 字）");
                    }
                    out.put(name, value.trim());
                }
            }
            for (String key : input.keySet()) {
                if (!defined.contains(key)) {
                    throw ApiException.badRequest("表单包含未定义字段：" + key);
                }
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("服务目录表单模板不合法，请联系管理员修正");
        }
        return out;
    }

    /** 我提交的申请 */
    public List<RequestView> myRequests(CurrentUser user) {
        requireEmployee(user);
        return esRepository.requestsByApplicant(user.id(), props.getListLimit()).stream()
                .map(this::view)
                .toList();
    }

    /** 待我审批的申请 */
    public List<RequestView> pendingApprovals(CurrentUser user) {
        requireEmployee(user);
        return esRepository.requestsForApprover(user.id(), props.getListLimit()).stream()
                .map(this::view)
                .toList();
    }

    /** 审批通过：先落审批留痕，再建工单并回写 ticket_no（IR-04 前置判定） */
    @Transactional
    /**
     * 审批通过（FR-ES-05、FR-ES-06）。
     *
     * <p>审批状态（APPROVING/APPROVED/REJECTED）与工单状态严格分离：
     * 审批通过才建工单并回写 ticketNo，之后进度一律读工单状态节点，
     * 不在申请单上另建一套"处理中/已完成"状态（§0.8 ES·进度跟踪）。</p>
     */
    public RequestView approve(CurrentUser user, String requestNo, String opinion) {
        requireEmployee(user);
        if (opinion == null || opinion.isBlank()) {
            throw ApiException.badRequest("审批意见必填");
        }
        RequestRow row = mustFind(requestNo);
        assertApprover(user, row);
        assertApproving(row);

        LocalDateTime now = TicketWorkflowRepository.now();
        CatalogRow catalog = esRepository.catalog(row.catalogCode())
                .orElseThrow(() -> ApiException.conflict("服务目录已停用，无法建单：" + row.catalogCode()));

        String ticketNo = createTicketFor(row.applicantId(), row.applicantName(), row.deptId(),
                catalog, row.requestNo(), parseForm(row.formJson()));

        esRepository.finishRequest(row.id(), "APPROVED", ticketNo, now);
        esRepository.insertApproval(row.requestNo(), user.id(), user.displayName(), "APPROVE",
                opinion.trim(), now);
        auditService.ok(user, AuditService.Action.SERVICE_APPROVE, "SERVICE_REQUEST", row.requestNo(),
                "服务申请审批通过并建单 " + ticketNo + "：" + catalog.name());

        return view(esRepository.findRequest(row.requestNo()).orElseThrow());
    }

    /** 审批驳回 */
    @Transactional
    public RequestView reject(CurrentUser user, String requestNo, String opinion) {
        requireEmployee(user);
        if (opinion == null || opinion.isBlank()) {
            throw ApiException.badRequest("驳回原因必填");
        }
        RequestRow row = mustFind(requestNo);
        assertApprover(user, row);
        assertApproving(row);

        LocalDateTime now = TicketWorkflowRepository.now();
        esRepository.finishRequest(row.id(), "REJECTED", null, now);
        esRepository.insertApproval(row.requestNo(), user.id(), user.displayName(), "REJECT",
                opinion.trim(), now);
        auditService.ok(user, AuditService.Action.SERVICE_APPROVE, "SERVICE_REQUEST", row.requestNo(),
                "服务申请驳回：" + opinion.trim());

        return view(esRepository.findRequest(row.requestNo()).orElseThrow());
    }

    /** 申请人撤回 */
    @Transactional
    public RequestView cancel(CurrentUser user, String requestNo, String opinion) {
        requireEmployee(user);
        RequestRow row = mustFind(requestNo);
        if (row.applicantId() != user.id()) {
            throw ApiException.forbidden("只有申请人本人可撤回");
        }
        assertApproving(row);

        LocalDateTime now = TicketWorkflowRepository.now();
        esRepository.finishRequest(row.id(), "CANCELED", null, now);
        esRepository.insertApproval(row.requestNo(), user.id(), user.displayName(), "CANCEL",
                opinion == null || opinion.isBlank() ? "申请人撤回" : opinion.trim(), now);
        return view(esRepository.findRequest(row.requestNo()).orElseThrow());
    }

    // ------------------------------------------------------------------ 内部方法

    private String createTicketFor(CurrentUser applicant, CatalogRow catalog, String requestNo,
                                   Map<String, String> form) {
        return createTicketFor(applicant.id(), applicant.displayName(), applicant.deptId(),
                catalog, requestNo, form);
    }

    private String createTicketFor(long applicantId, String applicantName, Long deptId,
                                   CatalogRow catalog, String requestNo, Map<String, String> form) {
        StringBuilder content = new StringBuilder("【服务申请】").append(catalog.name());
        if (catalog.slaNote() != null && !catalog.slaNote().isBlank()) {
            content.append("\nSLA：").append(catalog.slaNote());
        }
        if (form != null && !form.isEmpty()) {
            content.append("\n申请内容：");
            form.forEach((k, v) -> content.append("\n- ").append(k).append("：").append(v));
        }

        return intakeService.intake(applicantId, applicantName, new TicketIntakeService.Intake(
                "服务申请·" + catalog.name(),
                content.toString(),
                "SERVICE",
                "SELF_SERVICE",
                requestNo,
                2,
                null, deptId, null, null,
                "服务申请审批通过（" + requestNo + "）"));
    }

    private RequestView view(RequestRow row) {
        String catalogName = esRepository.catalog(row.catalogCode())
                .map(CatalogRow::name).orElse(row.catalogCode());
        String label = switch (row.status()) {
            case "APPROVING" -> "待审批";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            case "CANCELED" -> "已撤回";
            default -> row.status();
        };
        return new RequestView(row, catalogName, label, esRepository.approvals(row.requestNo()));
    }

    private RequestRow mustFind(String requestNo) {
        return esRepository.findRequest(requestNo)
                .orElseThrow(() -> ApiException.notFound("申请单不存在：" + requestNo));
    }

    private void assertApprover(CurrentUser user, RequestRow row) {
        if (row.approverId() != user.id() && !user.superAdmin()) {
            throw ApiException.forbidden("只有指定审批人或超管可审批该申请");
        }
    }

    private void assertApproving(RequestRow row) {
        if (!"APPROVING".equals(row.status())) {
            throw ApiException.conflict("申请单当前为 " + row.status() + "，不可再处理");
        }
    }

    private void requireEmployee(CurrentUser user) {
        if (user == null || !user.hasPermission("ticket:view")) {
            throw ApiException.forbidden("缺少权限：ticket:view");
        }
    }

    private String toJson(Map<String, String> form) {
        if (form == null || form.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(form);
        } catch (JsonProcessingException e) {
            throw ApiException.badRequest("申请内容格式非法");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseForm(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }
}
