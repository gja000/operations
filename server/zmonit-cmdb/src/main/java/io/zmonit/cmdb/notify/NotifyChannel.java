package io.zmonit.cmdb.notify;

import io.zmonit.cmdb.ce.AlertQueryClient;

import java.util.List;

/**
 * 通知渠道抽象。
 *
 * <p>ASM-006 未确认服务商（企业微信/钉钉/短信网关/电话外呼），
 * 因此这里只定义接口，禁止在业务代码里直连任何具体服务商或写死地址密钥。
 * 接入时新增一个实现类并注册为 Bean 即可，业务侧不感知。</p>
 */
public interface NotifyChannel {

    /** 渠道码：PHONE / IM / SMS / INBOX，需与 zmonit.alert.channels 配置值一致 */
    String code();

    /**
     * 发送一条告警通知。
     *
     * @return true 表示已送达；false 表示渠道未配置或发送失败（调用方据此记录降级）
     */
    boolean send(AlertQueryClient.AlertDto alert);

    /**
     * 按指定业务类型与接收方发送（升级通知使用，FR-OM-08）。
     *
     * <p>默认实现忽略业务类型与接收方，退化为普通发送——电话/短信/IM 在 ASM-006
     * 确认前没有实现，只有站内消息需要区分「升级」与「首次通知」以免被唯一键吞掉。</p>
     */
    default boolean sendTo(AlertQueryClient.AlertDto alert, String bizType, List<String> receivers) {
        return send(alert);
    }
}
