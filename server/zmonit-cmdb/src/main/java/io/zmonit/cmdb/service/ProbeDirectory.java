package io.zmonit.cmdb.service;

import io.zmonit.cmdb.ce.ProbeQueryClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 探针目录：IP → probe_id 换算。
 *
 * <p>存在意义：巡检与自动化都要「按资产找执行者」，若各自实现一份换算，
 * 一旦口径变化（如改为按 ci_no 关联，FR-CE-03 落地后）就会出现两套结果。
 * 统一收口在此，两处调用方只依赖本组件。</p>
 *
 * <p>边界：ce_probe 属主是 Go 采集网关，只能经 gRPC 读取（AGENTS.md §0.9）。</p>
 *
 * <p>数据范围：调度场景没有调用者身份，故不下推范围（scopeRestricted=false）；
 * 目标集合已由业务侧（计划范围 / 执行申请目标）限定，不需要再做二次裁剪。</p>
 */
@Component
public class ProbeDirectory {

    private static final Logger log = LoggerFactory.getLogger(ProbeDirectory.class);
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;

    private final ProbeQueryClient probeClient;

    public ProbeDirectory(ProbeQueryClient probeClient) {
        this.probeClient = probeClient;
    }

    /**
     * 拉取探针 IP 到标识的映射。
     *
     * <p>分页拉取：网关单页硬上限 100，超过一页必须翻页，
     * 否则部分资产永远匹配不到探针、任务静默漏发。</p>
     */
    public Map<String, String> ipToProbe() {
        Map<String, String> out = new HashMap<>();
        int pageNo = 1;
        try {
            while (pageNo <= MAX_PAGES) {
                ProbeQueryClient.ProbePage page =
                        probeClient.list(pageNo, PAGE_SIZE, "", -1, "", false, List.of());
                for (ProbeQueryClient.ProbeDto p : page.list()) {
                    if (p.ip() != null && !p.ip().isBlank()) {
                        out.putIfAbsent(p.ip(), p.probeId());
                    }
                }
                if (page.list().size() < PAGE_SIZE || (long) pageNo * PAGE_SIZE >= page.total()) {
                    break;
                }
                pageNo++;
            }
        } catch (RuntimeException e) {
            log.warn("探针台账读取失败，本轮将无法定位执行探针：{}", e.getMessage());
        }
        return out;
    }

    /** 单资产 IP 对应的探针标识，找不到返回 null */
    public String probeOf(String ip) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        return ipToProbe().get(ip);
    }
}
