package io.zmonit.cmdb.ticket;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 状态转移表测试（IR-03）。
 *
 * <p>覆盖：主链、旁支、终态、以及「跳过中间状态」等非法流转必须被拒。</p>
 */
class TicketTransitionsTest {

    @Test
    @DisplayName("主链：待派单→已派单→处理中→待验收→已关闭")
    void mainChain() {
        assertEquals(TicketState.DISPATCHED,
                TicketTransitions.target(TicketState.PENDING_DISPATCH, TicketAction.DISPATCH));
        assertEquals(TicketState.PROCESSING,
                TicketTransitions.target(TicketState.DISPATCHED, TicketAction.ACCEPT));
        assertEquals(TicketState.PENDING_ACCEPT,
                TicketTransitions.target(TicketState.PROCESSING, TicketAction.RESOLVE));
        assertEquals(TicketState.CLOSED,
                TicketTransitions.target(TicketState.PENDING_ACCEPT, TicketAction.CLOSE));
    }

    @Test
    @DisplayName("旁支：挂起/恢复、转派、重新打开、取消")
    void sideBranches() {
        assertEquals(TicketState.HUNG,
                TicketTransitions.target(TicketState.PROCESSING, TicketAction.HANG));
        assertEquals(TicketState.PROCESSING,
                TicketTransitions.target(TicketState.HUNG, TicketAction.RESUME));
        // 转派不推进状态
        assertEquals(TicketState.DISPATCHED,
                TicketTransitions.target(TicketState.DISPATCHED, TicketAction.TRANSFER));
        assertEquals(TicketState.DISPATCHED,
                TicketTransitions.target(TicketState.PROCESSING, TicketAction.TRANSFER));
        // 验收不通过退回处理中
        assertEquals(TicketState.PROCESSING,
                TicketTransitions.target(TicketState.PENDING_ACCEPT, TicketAction.REOPEN));
        // 关闭后重新打开
        assertEquals(TicketState.PROCESSING,
                TicketTransitions.target(TicketState.CLOSED, TicketAction.REOPEN));
        assertEquals(TicketState.CANCELED,
                TicketTransitions.target(TicketState.PENDING_DISPATCH, TicketAction.CANCEL));
    }

    @Test
    @DisplayName("非法流转一律拒绝：跳级、逆流、终态再流转")
    void illegalTransitionsRejected() {
        // 跳过派单直接处理
        assertNull(TicketTransitions.target(TicketState.PENDING_DISPATCH, TicketAction.ACCEPT));
        // 跳级关闭
        assertNull(TicketTransitions.target(TicketState.PENDING_DISPATCH, TicketAction.CLOSE));
        assertNull(TicketTransitions.target(TicketState.PROCESSING, TicketAction.CLOSE));
        // 逆流
        assertNull(TicketTransitions.target(TicketState.PENDING_ACCEPT, TicketAction.HANG));
        assertNull(TicketTransitions.target(TicketState.DISPATCHED, TicketAction.DISPATCH));
        // 已关闭不可再接单、挂起、取消
        assertNull(TicketTransitions.target(TicketState.CLOSED, TicketAction.ACCEPT));
        assertNull(TicketTransitions.target(TicketState.CLOSED, TicketAction.CANCEL));
        // 取消是终点
        for (TicketAction action : TicketAction.values()) {
            assertNull(TicketTransitions.target(TicketState.CANCELED, action),
                    "取消态不应允许动作 " + action);
        }
    }

    @Test
    @DisplayName("可选动作集合与状态一致，供前端按钮与错误提示使用")
    void allowedActions() {
        assertEquals(List.of(TicketAction.DISPATCH, TicketAction.CANCEL),
                List.copyOf(TicketTransitions.actionsOf(TicketState.PENDING_DISPATCH)));
        assertTrue(TicketTransitions.actionsOf(TicketState.CANCELED).isEmpty());
        assertTrue(TicketTransitions.allows(TicketState.HUNG, TicketAction.RESUME));
        assertTrue(!TicketTransitions.allows(TicketState.HUNG, TicketAction.RESOLVE));
    }
}
