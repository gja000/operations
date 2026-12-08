package io.zmonit.cmdb.ticket;

/**
 * 工单流转动作（IR-03）。
 *
 * <p>动作与目标状态解耦：同一个动作在不同状态下的目标状态由
 * {@link TicketTransitions} 的显式转移表决定，禁止在业务代码里散落 if-else。</p>
 *
 * <p>{@code permission} 为 null 表示「处理人本人可执行」，由服务层按
 * 处理人 / 超管 / 派单权限三者之一放行。</p>
 */
public enum TicketAction {

    /** 派单：支持指定处理人，未指定时按四要素自动判定，缺要素降级人工池 */
    DISPATCH("派单", "ticket:dispatch"),
    /** 转派：换人但状态不前进 */
    TRANSFER("转派", "ticket:dispatch"),
    /** 接单：处理人开始处理，记录首次响应时刻 */
    ACCEPT("接单", null),
    /** 提交处理结果：进入待验收（验收与关闭独立于处理，FR-OM-14） */
    RESOLVE("提交处理结果", null),
    /** 挂起：SLA 计时暂停 */
    HANG("挂起", null),
    /** 恢复：SLA 计时顺延挂起时长 */
    RESUME("恢复处理", null),
    /** 关闭：验收通过后的闭环终点 */
    CLOSE("关闭", "ticket:close"),
    /** 重新打开：已关闭 / 验收不通过时回到处理中 */
    REOPEN("重新打开", null),
    /** 取消：不再需要处理的单据 */
    CANCEL("取消", "ticket:dispatch");

    private final String label;
    private final String permission;

    TicketAction(String label, String permission) {
        this.label = label;
        this.permission = permission;
    }

    public String label() {
        return label;
    }

    public String permission() {
        return permission;
    }
}
