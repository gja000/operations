package io.zmonit.cmdb.repo;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * 工单数据访问层（ticket 属主为 Java）。
 *
 * <p>P4 只需要「告警自动生成工单并流转至工单中心」（FR-OM-10），
 * 完整状态机、SLA 与派单属 P5（FR-OM-12~14），此处仅落状态初值 {@code PENDING_DISPATCH}，
 * 不提前实现流转规则，避免与 P5 的设计冲突。</p>
 */
@Repository
public class TicketRepository {

    private final JdbcTemplate jdbc;

    public TicketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record NewTicket(String title, String content, String type, String sourceType,
                            String sourceNo, int priority, String assetCiNo, String sourceIp,
                            Long deptId, Long bizId, Long idcId) {
    }

    public Optional<String> findTicketNoBySource(String sourceType, String sourceNo) {
        List<String> list = jdbc.queryForList(
                "SELECT ticket_no FROM ticket WHERE source_type = ? AND source_no = ?",
                String.class, sourceType, sourceNo);
        return list.stream().findFirst();
    }

    /** 响应状态：供告警升级判定「是否已有人响应」（FR-OM-08） */
    public record ResponseState(String ticketNo, String status, LocalDateTime firstResponseAt) {
    }

    /**
     * 按来源查工单响应状态。
     *
     * <p>同一来源理论上唯一（{@code uk_source}），仍按 id 倒序取最新一条，
     * 避免历史脏数据导致取到旧单误判「已响应」。</p>
     */
    public Optional<ResponseState> findResponseState(String sourceType, String sourceNo) {
        return jdbc.query("""
                        SELECT ticket_no, status, first_response_at FROM ticket
                         WHERE source_type = ? AND source_no = ? ORDER BY id DESC LIMIT 1""",
                (rs, i) -> new ResponseState(rs.getString("ticket_no"), rs.getString("status"),
                        rs.getObject("first_response_at", LocalDateTime.class)),
                sourceType, sourceNo).stream().findFirst();
    }

    /**
     * 建单（幂等）。
     *
     * <p>并发或重复扫描时依赖唯一键 {@code uk_source(source_type, source_no)} 拦截，
     * 撞键即返回已有工单号，不会产生第二张单（IR-09）。</p>
     */
    public String insertOrGet(NewTicket t) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO ticket
                            (ticket_no, title, content, type, source_type, source_no, priority, status,
                             asset_ci_no, source_ip, dept_id, biz_id, idc_id, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING_DISPATCH', ?, ?, ?, ?, ?, ?, ?)""",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, "TMP-" + System.nanoTime());
                ps.setString(2, t.title());
                ps.setString(3, t.content());
                ps.setString(4, t.type());
                ps.setString(5, t.sourceType());
                ps.setString(6, t.sourceNo());
                ps.setInt(7, t.priority());
                ps.setString(8, t.assetCiNo());
                ps.setString(9, t.sourceIp());
                ps.setObject(10, t.deptId());
                ps.setObject(11, t.bizId());
                ps.setObject(12, t.idcId());
                ps.setObject(13, now);
                ps.setObject(14, now);
                return ps;
            }, keyHolder);

            Number key = keyHolder.getKey();
            long id = key == null ? 0 : key.longValue();
            String ticketNo = String.format("TK%s-%06d", now.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")), id);
            jdbc.update("UPDATE ticket SET ticket_no = ? WHERE id = ?", ticketNo, id);
            return ticketNo;
        } catch (DuplicateKeyException e) {
            // 已有同源工单：返回既有编号，保证调用方幂等
            return findTicketNoBySource(t.sourceType(), t.sourceNo())
                    .orElseThrow(() -> new IllegalStateException("同源工单已存在但无法读取：" + t.sourceNo(), e));
        }
    }

    public long countByStatus(String status) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM ticket WHERE status = ?", Long.class, status);
        return n == null ? 0 : n;
    }
}
