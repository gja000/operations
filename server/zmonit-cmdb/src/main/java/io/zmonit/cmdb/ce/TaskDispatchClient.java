package io.zmonit.cmdb.ce;

import io.grpc.ManagedChannel;
import io.grpc.StatusRuntimeException;
import io.zmonit.api.ce.v1.CollectReport;
import io.zmonit.api.ce.v1.CreateTaskRequest;
import io.zmonit.api.ce.v1.ListReportsRequest;
import io.zmonit.api.ce.v1.ListReportsResponse;
import io.zmonit.api.ce.v1.ListTasksRequest;
import io.zmonit.api.ce.v1.ListTasksResponse;
import io.zmonit.api.ce.v1.TaskDispatchGrpc;
import io.zmonit.api.ce.v1.TaskView;
import io.zmonit.cmdb.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 任务通道客户端（FR-OM-15~17 巡检、FR-OM-21~23 自动化、FR-CE-03 拓扑发现）。
 *
 * <p>边界（AGENTS.md §0.9）：ce_task / ce_collect_report 属主是 Go 采集网关，
 * Java 侧不得直连，只能经本客户端下发与读取。</p>
 *
 * <p>审批（IR-04）：SCRIPT 任务的审批判定在本侧自动化域完成，
 * 网关仅校验请求里是否带 approval_no。缺审批号时网关返回 FAILED_PRECONDITION，
 * 本客户端将其映射为 409，避免被当成系统异常重试。</p>
 */
@Component
public class TaskDispatchClient {

    private final TaskDispatchGrpc.TaskDispatchBlockingStub stub;
    private final long timeoutMs;

    public TaskDispatchClient(ManagedChannel channel,
                              @Value("${zmonit.ce.timeout-ms:3000}") long timeoutMs) {
        this.stub = TaskDispatchGrpc.newBlockingStub(channel);
        this.timeoutMs = timeoutMs;
    }

    /** 任务视图；时间统一转 ISO-8601 字符串，前端不做时区推断 */
    public record TaskDto(String taskId, String taskType, String probeId, String targetId,
                          String batchId, int status, int attemptCount, int maxAttempt,
                          String resultSummary, String errorCode,
                          String createdAt, String dispatchedAt, String finishedAt, String deadlineAt) {
    }

    public record ReportDto(String probeId, String taskId, String targetId, String collectType,
                            String payload, String collectedAt, String receivedAt, boolean fromCache) {
    }

    public record ReportPage(List<ReportDto> list, long total) {
    }

    /** 下发任务；taskId 为幂等键，重复调用返回已有任务 */
    public TaskDto createTask(String taskId, String taskType, String probeId, String targetId,
                              String batchId, String paramsJson, int priority,
                              int maxAttempt, Long deadlineAt) {
        CreateTaskRequest.Builder builder = CreateTaskRequest.newBuilder()
                .setTaskId(nullToEmpty(taskId))
                .setTaskType(nullToEmpty(taskType))
                .setProbeId(nullToEmpty(probeId))
                .setTargetId(nullToEmpty(targetId))
                .setBatchId(nullToEmpty(batchId))
                .setParamsJson(nullToEmpty(paramsJson))
                .setPriority(priority)
                .setMaxAttempt(maxAttempt);
        if (deadlineAt != null) {
            builder.setDeadlineAt(deadlineAt);
        }
        try {
            TaskView view = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .createTask(builder.build());
            return toTaskDto(view);
        } catch (StatusRuntimeException e) {
            throw translate(e, "下发任务");
        }
    }

    /** 按标识批量查询任务状态 */
    public List<TaskDto> listTasksByIds(List<String> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return List.of();
        }
        try {
            ListTasksResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listTasks(ListTasksRequest.newBuilder()
                            .addAllTaskIds(taskIds)
                            .setLimit(200)
                            .build());
            return response.getListList().stream().map(TaskDispatchClient::toTaskDto).toList();
        } catch (StatusRuntimeException e) {
            throw translate(e, "查询任务");
        }
    }

    /** 读取采集回执原文（巡检报告、拓扑发现结果） */
    public ReportPage listReports(List<String> taskIds, String probeId, String collectType, Long fromTs) {
        ListReportsRequest.Builder builder = ListReportsRequest.newBuilder()
                .setProbeId(nullToEmpty(probeId))
                .setCollectType(nullToEmpty(collectType))
                .setLimit(200);
        if (taskIds != null) {
            builder.addAllTaskIds(taskIds);
        }
        if (fromTs != null && fromTs > 0) {
            builder.setFromTs(fromTs);
        }
        try {
            ListReportsResponse response = stub.withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS)
                    .listReports(builder.build());
            List<ReportDto> list = response.getListList().stream()
                    .map(TaskDispatchClient::toReportDto).toList();
            return new ReportPage(list, response.getTotal());
        } catch (StatusRuntimeException e) {
            throw translate(e, "读取采集回执");
        }
    }

    // ------------------------------------------------------------------ 转换

    private static TaskDto toTaskDto(TaskView v) {
        return new TaskDto(v.getTaskId(), v.getTaskType(), v.getProbeId(), v.getTargetId(),
                v.getBatchId(), v.getStatus(), v.getAttemptCount(), v.getMaxAttempt(),
                v.getResultSummary(), v.getErrorCode(),
                toIso(v.getCreatedAt()), toIso(v.getDispatchedAt()),
                toIso(v.getFinishedAt()), toIso(v.getDeadlineAt()));
    }

    private static ReportDto toReportDto(CollectReport r) {
        return new ReportDto(r.getProbeId(), r.getTaskId(), r.getTargetId(), r.getCollectType(),
                r.getPayload(), toIso(r.getCollectedAt()), toIso(r.getReceivedAt()), r.getFromCache());
    }

    private static String toIso(long epochMilli) {
        return epochMilli <= 0 ? null : Instant.ofEpochMilli(epochMilli).toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static ApiException translate(StatusRuntimeException e, String action) {
        return switch (e.getStatus().getCode()) {
            case DEADLINE_EXCEEDED -> ApiException.dependencyFailure(action + "超时，采集网关无响应");
            case UNAVAILABLE -> ApiException.dependencyFailure(action + "失败，采集网关不可用");
            // 审批号缺失 / 任务类型不被允许：属调用方前置条件不满足，不能当系统异常重试
            case FAILED_PRECONDITION -> ApiException.conflict(
                    e.getStatus().getDescription() == null ? "前置条件不满足" : e.getStatus().getDescription());
            case INVALID_ARGUMENT -> ApiException.badRequest(
                    e.getStatus().getDescription() == null ? "参数非法" : e.getStatus().getDescription());
            default -> ApiException.dependencyFailure(action + "失败（" + e.getStatus().getCode() + "）");
        };
    }
}
