package io.zmonit.cmdb.ticket;

import io.zmonit.cmdb.common.ApiException;

/**
 * 工单状态（FR-OM-12，§7.2）。
 *
 * <p>主链：待派单 → 已派单 → 处理中 → 待验收 → 已关闭；旁支：挂起 / 取消（转派与重新打开不改变状态集合）。
 * {@link #CLOSED} 是闭环唯一终点，挂起等旁支状态不代表闭环。</p>
 */
public enum TicketState {

    PENDING_DISPATCH("待派单"),
    DISPATCHED("已派单"),
    PROCESSING("处理中"),
    PENDING_ACCEPT("待验收"),
    CLOSED("已关闭"),
    HUNG("挂起"),
    CANCELED("取消");

    private final String label;

    TicketState(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 终态：不再接受任何流转（重新打开由 CLOSED 的专用动作处理） */
    public boolean terminal() {
        return this == CLOSED || this == CANCELED;
    }

    public static TicketState of(String code) {
        if (code == null || code.isBlank()) {
            throw ApiException.badRequest("状态码不可为空");
        }
        for (TicketState state : values()) {
            if (state.name().equals(code)) {
                return state;
            }
        }
        throw ApiException.badRequest("未知工单状态：" + code);
    }
}
