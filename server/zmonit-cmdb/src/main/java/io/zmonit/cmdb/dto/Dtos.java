package io.zmonit.cmdb.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/** P1 阶段 DTO 集合，字段与 db/ddl/V1.0__cmdb_core.sql 对齐。 */
public final class Dtos {

    private Dtos() {
    }

    public record PageResult<T>(long total, int pageNo, int pageSize, List<T> list) {
    }

    public record AssetView(
            long id,
            String ciNo,
            String ciType,
            String name,
            String model,
            String ip,
            String sn,
            String osType,
            Long deptId,
            String deptName,
            Long bizId,
            String bizName,
            Long idcId,
            String idcName,
            Long ownerUserId,
            String ownerName,
            Integer level,
            String status,
            Integer healthScore,
            String source,
            String lockedFields,
            Integer version,
            LocalDateTime updatedAt
    ) {
    }

    public record AssetUpsertRequest(
            @NotBlank(message = "不能为空") @Size(max = 64) String ciNo,
            @NotBlank(message = "不能为空")
            @Pattern(regexp = "APPLICATION|HOST|DATABASE|MIDDLEWARE|NETWORK|STORAGE|OTHER", message = "取值非法") String ciType,
            @NotBlank(message = "不能为空") @Size(max = 128) String name,
            @Size(max = 128) String model,
            @Size(max = 64) String ip,
            @Size(max = 128) String sn,
            @Size(max = 32) String osType,
            Long deptId,
            Long bizId,
            Long idcId,
            Long ownerUserId,
            @Min(1) @Max(4) Integer level,
            @Pattern(regexp = "RUNNING|ALERT|OFFLINE|MAINTENANCE", message = "取值非法") String status,
            @Min(0) @Max(100) Integer healthScore,
            @Pattern(regexp = "MANUAL|AUTO", message = "取值非法") String source,
            @Size(max = 512) String lockedFields
    ) {
    }

    public record RelationView(String ciNo, String name, String ciType, String status, String relationType) {
    }

    public record OptionView(long id, String code, String name) {
    }

    public record MetaView(List<OptionView> departments, List<OptionView> idcs, List<OptionView> bizs,
                           List<String> ciTypes, List<String> statuses) {
    }

    public record ScopeView(String scopeType, long scopeId, String scopeName) {
    }

    public record UserView(long id, String username, String displayName, long deptId,
                           List<String> roles, List<String> permissions, boolean superAdmin,
                           List<ScopeView> scopes) {
    }
}
