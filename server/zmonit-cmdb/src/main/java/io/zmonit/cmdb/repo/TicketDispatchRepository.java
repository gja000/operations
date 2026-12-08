package io.zmonit.cmdb.repo;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 派单四要素的数据来源（FR-OM-13）：技能组、值班表、处理人身份。
 *
 * <p>四要素为「资产归属 / 技能组 / 值班表 / 处理人负载」：
 * 归属来自工单冗余字段，负载由 {@link TicketWorkflowRepository#activeCountOf} 统计，
 * 本类只负责剩下两项。缺任一项都必须由上层降级人工池，不得在此随机挑人。</p>
 */
@Repository
public class TicketDispatchRepository {

    private final JdbcTemplate jdbc;

    public TicketDispatchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record GroupRow(long id, String code, String name, Long bizId, Long idcId) {
    }

    public record DutyRow(long userId, String userName) {
    }

    /**
     * 选取匹配工单归属的技能组：业务线与机房都精确匹配的组优先，
     * 其次业务线匹配，再其次机房匹配，最后退回通用组（两列均为 NULL）。
     */
    public Optional<GroupRow> matchGroup(Long bizId, Long idcId) {
        StringBuilder where = new StringBuilder("enabled = 1");
        List<Object> args = new ArrayList<>();
        if (bizId == null) {
            where.append(" AND biz_id IS NULL");
        } else {
            where.append(" AND (biz_id IS NULL OR biz_id = ?)");
            args.add(bizId);
        }
        if (idcId == null) {
            where.append(" AND idc_id IS NULL");
        } else {
            where.append(" AND (idc_id IS NULL OR idc_id = ?)");
            args.add(idcId);
        }
        List<GroupRow> rows = jdbc.query("""
                SELECT id, code, name, biz_id, idc_id
                  FROM ticket_handler_group
                 WHERE
                """ + where + """
                 ORDER BY (biz_id IS NOT NULL) DESC, (idc_id IS NOT NULL) DESC, id ASC
                 LIMIT 1""",
                (rs, i) -> new GroupRow(
                        rs.getLong("id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getObject("biz_id") == null ? null : rs.getLong("biz_id"),
                        rs.getObject("idc_id") == null ? null : rs.getLong("idc_id")),
                args.toArray());
        return rows.stream().findFirst();
    }

    /** 指定时刻在班的人员（含跨天排班，按 [slot_start, slot_end) 判断） */
    public List<DutyRow> dutyOn(long groupId, LocalDateTime at) {
        return jdbc.query("""
                SELECT user_id, user_name
                  FROM ticket_handler_duty
                 WHERE group_id = ? AND enabled = 1
                   AND slot_start <= ? AND slot_end > ?
                 ORDER BY user_id ASC""",
                (rs, i) -> new DutyRow(rs.getLong("user_id"), rs.getString("user_name")),
                groupId, at, at);
    }

    /** 用户显示名（人工派单时校验用户存在并取快照） */
    public Optional<String> displayNameOf(long userId) {
        List<String> rows = jdbc.queryForList(
                "SELECT display_name FROM sys_user WHERE id = ? AND status = 1", String.class, userId);
        return rows.stream().findFirst();
    }

    public Optional<String> groupName(long groupId) {
        List<String> rows = jdbc.queryForList(
                "SELECT name FROM ticket_handler_group WHERE id = ?", String.class, groupId);
        return rows.stream().findFirst();
    }

    /** 可派单候选人（运维/值班/管理员角色，含在办单数），供人工派单选择 */
    public record HandlerRow(long userId, String displayName, long activeCount) {
    }

    public List<HandlerRow> candidates() {
        return jdbc.query("""
                SELECT u.id, u.display_name, COUNT(t.id) AS active_count
                  FROM sys_user u
                  JOIN sys_user_role ur ON ur.user_id = u.id
                  JOIN sys_role r ON r.id = ur.role_id
                  LEFT JOIN ticket t
                         ON t.assignee_id = u.id
                        AND t.status IN ('DISPATCHED', 'PROCESSING', 'HUNG')
                 WHERE u.status = 1
                   AND r.code IN ('SYS_ADMIN', 'OPS_ENGINEER', 'DUTY')
                 GROUP BY u.id, u.display_name
                 ORDER BY active_count ASC, u.id ASC""",
                (rs, i) -> new HandlerRow(
                        rs.getLong("id"),
                        rs.getString("display_name"),
                        rs.getLong("active_count")));
    }
}
