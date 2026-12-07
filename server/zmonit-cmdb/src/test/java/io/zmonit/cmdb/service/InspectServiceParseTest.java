package io.zmonit.cmdb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 巡检报告解析与判档（FR-OM-15/16，§0.8「解析失败可溯」）。
 *
 * <p>核心断言：<b>没取到值不等于正常</b>。模板里写错一个键时探针只回 error 不回 value，
 * 若判成 PASS 页面会显示「全部检查项正常」——巡检假阳性比漏检更危险。</p>
 */
class InspectServiceParseTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** parse 只依赖 mapper 与 defs，其余协作对象与判档无关，传 null 即可 */
    private final InspectService service = new InspectService(
            null, null, null, null, null, null, mapper, 500, 60, 180);

    private Map<String, InspectService.ItemDef> defs() {
        Map<String, InspectService.ItemDef> defs = new LinkedHashMap<>();
        defs.put("cpu", new InspectService.ItemDef("cpu", "CPU 使用率", "%", "HIGH", 85d, 95d));
        defs.put("disk", new InspectService.ItemDef("disk", "磁盘使用率", "%", "HIGH", 80d, 90d));
        defs.put("free", new InspectService.ItemDef("free", "可用连接数", "", "LOW", 100d, 10d));
        return defs;
    }

    @Test
    @DisplayName("全部检查项在阈值内 → PASS，无异常项")
    void allNormal() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"cpu\",\"value\":12.5},{\"key\":\"disk\",\"value\":40}]}", defs());
        assertEquals("PASS", r.status());
        assertEquals("全部检查项正常", r.summary());
        assertEquals(0, r.issues().size());
    }

    @Test
    @DisplayName("达到 crit 阈值 → FAIL，异常项级别 CRIT")
    void critical() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"cpu\",\"value\":99}]}", defs());
        assertEquals("FAIL", r.status());
        assertEquals(1, r.issues().size());
        assertEquals("CRIT", r.issues().get(0).severity());
        assertEquals("99.00%", r.issues().get(0).valueText());
    }

    @Test
    @DisplayName("超 warn 未到 crit → WARN")
    void warning() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"cpu\",\"value\":88}]}", defs());
        assertEquals("WARN", r.status());
        assertEquals("WARN", r.issues().get(0).severity());
    }

    @Test
    @DisplayName("direction=LOW 的检查项按「越低越差」判档，不能假定越大越差")
    void lowDirection() {
        assertEquals("PASS", service.parse("{\"items\":[{\"key\":\"free\",\"value\":500}]}", defs()).status());
        assertEquals("WARN", service.parse("{\"items\":[{\"key\":\"free\",\"value\":90}]}", defs()).status());
        assertEquals("FAIL", service.parse("{\"items\":[{\"key\":\"free\",\"value\":5}]}", defs()).status());
    }

    @Test
    @DisplayName("探针回 error（如 collect:memory 不支持）→ PARTIAL，异常项级别 UNKNOWN")
    void itemErrorIsNotPass() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"cpu\",\"value\":10},"
                        + "{\"key\":\"memory\",\"name\":\"内存使用率\",\"value\":null,"
                        + "\"error\":\"不支持取值的检查项: collect:memory\"}]}", defs());
        assertEquals("PARTIAL", r.status());
        assertTrue(r.summary().contains("1 项取值失败"), "摘要须说明取值失败：" + r.summary());
        assertEquals(1, r.issues().size());
        assertEquals("UNKNOWN", r.issues().get(0).severity());
        assertEquals("memory", r.issues().get(0).key());
        assertEquals("取值失败：不支持取值的检查项: collect:memory", r.issues().get(0).valueText());
    }

    @Test
    @DisplayName("value 缺失且无 error 字段 → 同样不算通过")
    void missingValueIsNotPass() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"disk\"}]}", defs());
        assertEquals("PARTIAL", r.status());
        assertEquals("UNKNOWN", r.issues().get(0).severity());
        assertEquals("未取到值", r.issues().get(0).valueText());
    }

    @Test
    @DisplayName("CRIT 与取值失败并存 → FAIL 优先，摘要同时说明取值失败数")
    void criticalOutranksPartial() {
        InspectService.ParsedReport r = service.parse(
                "{\"items\":[{\"key\":\"cpu\",\"value\":99},"
                        + "{\"key\":\"memory\",\"value\":null,\"error\":\"不支持\"}]}", defs());
        assertEquals("FAIL", r.status());
        assertTrue(r.summary().contains("另有 1 项取值失败"), "摘要：" + r.summary());
        assertEquals(2, r.issues().size());
    }

    @Test
    @DisplayName("items 为空数组 → FAIL，不得报「全部检查项正常」")
    void emptyItems() {
        InspectService.ParsedReport r = service.parse("{\"items\":[]}", defs());
        assertEquals("FAIL", r.status());
        assertEquals(0, r.issues().size());
        assertTrue(r.summary().contains("无检查项结果"), "摘要：" + r.summary());
    }

    @Test
    @DisplayName("报告结构不符 → FAIL")
    void brokenStructure() {
        assertEquals("FAIL", service.parse("{\"foo\":1}", defs()).status());
        assertEquals("FAIL", service.parse("not-json", defs()).status());
        assertEquals("FAIL", service.parse(null, defs()).status());
    }

    @Test
    @DisplayName("同一报告重复解析结果一致（重复 sync 不改变结论）")
    void repeatable() {
        String payload = "{\"items\":[{\"key\":\"cpu\",\"value\":88},"
                + "{\"key\":\"memory\",\"value\":null,\"error\":\"不支持\"}]}";
        InspectService.ParsedReport first = service.parse(payload, defs());
        InspectService.ParsedReport second = service.parse(payload, defs());
        assertEquals(first.status(), second.status());
        assertEquals(first.summary(), second.summary());
        assertEquals(first.issues().size(), second.issues().size());
        assertEquals(first.itemsJson(), second.itemsJson());
    }
}
