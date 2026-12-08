package io.zmonit.cmdb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 员工自助端策略参数（FR-ES-01~12）。
 *
 * <p>§0.11 ①：自助报障的默认优先级、催办频控窗口、列表上限一律配置化，
 * 不在代码里写死业务阈值。</p>
 */
@Component
@ConfigurationProperties(prefix = "zmonit.es")
public class EsProperties {

    /** 自助报障默认优先级（0-4）；员工不自选级别，避免把个人报障提成 P0 挤占资源 */
    private int defaultPriority = 3;

    /** 同一用户对同一工单的催办最小间隔（分钟），FR-ES-07 频次控制 */
    private int urgeIntervalMinutes = 30;

    /** 单据/知识检索单次返回上限 */
    private int listLimit = 50;

    public int getDefaultPriority() {
        return defaultPriority;
    }

    public void setDefaultPriority(int defaultPriority) {
        this.defaultPriority = defaultPriority;
    }

    public int getUrgeIntervalMinutes() {
        return urgeIntervalMinutes;
    }

    public void setUrgeIntervalMinutes(int urgeIntervalMinutes) {
        this.urgeIntervalMinutes = urgeIntervalMinutes;
    }

    public int getListLimit() {
        return listLimit;
    }

    public void setListLimit(int listLimit) {
        this.listLimit = listLimit;
    }
}
