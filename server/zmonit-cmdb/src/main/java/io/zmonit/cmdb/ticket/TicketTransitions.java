package io.zmonit.cmdb.ticket;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 工单状态转移表（IR-03：显式转移表驱动，非法转移直接拒绝）。
 *
 * <p>表即唯一真源：新增状态或动作必须改这里，不得在 Service 中写条件分支。
 * 与需求 §7.2 对应关系：</p>
 *
 * <pre>
 * 待派单 --派单--> 已派单 --接单--> 处理中 --提交--> 待验收 --关闭--> 已关闭
 *    |               |  ^            |  ^             |                 |
 *    |               |  +--转派------+  |             +--重新打开--------+
 *    |               |                 |
 *    |               +-------转派------+
 *    +--取消--> 取消    处理中 --挂起--> 挂起 --恢复--> 处理中
 * </pre>
 */
public final class TicketTransitions {

    /** from -> (action -> to) */
    private static final Map<TicketState, Map<TicketAction, TicketState>> TABLE;

    static {
        Map<TicketState, Map<TicketAction, TicketState>> table = new EnumMap<>(TicketState.class);

        Map<TicketAction, TicketState> pending = new EnumMap<>(TicketAction.class);
        pending.put(TicketAction.DISPATCH, TicketState.DISPATCHED);
        pending.put(TicketAction.CANCEL, TicketState.CANCELED);
        table.put(TicketState.PENDING_DISPATCH, pending);

        Map<TicketAction, TicketState> dispatched = new EnumMap<>(TicketAction.class);
        dispatched.put(TicketAction.ACCEPT, TicketState.PROCESSING);
        dispatched.put(TicketAction.TRANSFER, TicketState.DISPATCHED);
        dispatched.put(TicketAction.CANCEL, TicketState.CANCELED);
        table.put(TicketState.DISPATCHED, dispatched);

        Map<TicketAction, TicketState> processing = new EnumMap<>(TicketAction.class);
        processing.put(TicketAction.RESOLVE, TicketState.PENDING_ACCEPT);
        processing.put(TicketAction.HANG, TicketState.HUNG);
        processing.put(TicketAction.TRANSFER, TicketState.DISPATCHED);
        processing.put(TicketAction.CANCEL, TicketState.CANCELED);
        table.put(TicketState.PROCESSING, processing);

        Map<TicketAction, TicketState> hung = new EnumMap<>(TicketAction.class);
        hung.put(TicketAction.RESUME, TicketState.PROCESSING);
        hung.put(TicketAction.CANCEL, TicketState.CANCELED);
        table.put(TicketState.HUNG, hung);

        Map<TicketAction, TicketState> pendingAccept = new EnumMap<>(TicketAction.class);
        pendingAccept.put(TicketAction.CLOSE, TicketState.CLOSED);
        // 验收不通过：退回处理中继续处理，而不是直接关闭（FR-OM-14 验收与关闭独立）
        pendingAccept.put(TicketAction.REOPEN, TicketState.PROCESSING);
        table.put(TicketState.PENDING_ACCEPT, pendingAccept);

        Map<TicketAction, TicketState> closed = new EnumMap<>(TicketAction.class);
        closed.put(TicketAction.REOPEN, TicketState.PROCESSING);
        table.put(TicketState.CLOSED, closed);

        // 取消为终点，不登记任何动作；显式置空便于阅读者确认「不可再流转」

        TABLE = Collections.unmodifiableMap(table);
    }

    private TicketTransitions() {
    }

    /** 目标状态；非法流转返回 null，由调用方转成 409 并带上当前状态与可选动作 */
    public static TicketState target(TicketState from, TicketAction action) {
        Map<TicketAction, TicketState> row = TABLE.get(from);
        return row == null ? null : row.get(action);
    }

    /** 当前状态下可执行的动作，用于错误提示与前端按钮控制 */
    public static Set<TicketAction> actionsOf(TicketState from) {
        Map<TicketAction, TicketState> row = TABLE.get(from);
        if (row == null || row.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(row.keySet()));
    }

    /** 是否可执行某动作（不抛异常，供服务层做前置校验） */
    public static boolean allows(TicketState from, TicketAction action) {
        return target(from, action) != null;
    }
}
