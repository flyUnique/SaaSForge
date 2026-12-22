package io.saasforge.ledger.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class LedgerErrors {
    private LedgerErrors() { }
    public static ApplicationException invalid(String code) {
        String message = switch (code) {
            case "LEDGER_QUERY_INVALID" -> "查询参数无效，请检查类型和分组条件";
            case "LEDGER_PAGE_INVALID" -> "分页参数无效，每页最多读取 100 行";
            case "LEDGER_UNIT_DIMENSION_REQUIRED" -> "分组条件需要包含金额对应的币种或计量单位";
            case "LEDGER_ROW_LIMIT", "LEDGER_SNAPSHOT_TOO_LARGE", "LEDGER_VALUE_TOO_LARGE" -> "数据超出本次查询容量，请缩小查询范围";
            case "LEDGER_SOURCE_CHANGED", "LEDGER_DEFINITION_CHANGED" -> "数据源权限或台账规则已更新，请重新查询";
            case "LEDGER_SOURCE_INVALID" -> "数据源返回的数据不符合台账定义，请联系管理员";
            case "LEDGER_DRILL_UNAVAILABLE", "LEDGER_ROW_UNAVAILABLE" -> "当前记录不能继续钻取，请刷新后重试";
            case "LEDGER_LINEAGE_UNAVAILABLE" -> "当前记录尚未提供来源查询能力";
            case "LEDGER_LINEAGE_INVALID" -> "来源关系暂时无法读取，请联系管理员";
            default -> "台账请求或配置无效，请检查后重试";
        };
        return new ApplicationException(ErrorType.BAD_REQUEST, code, message);
    }
    public static ApplicationException unavailable() {
        return new ApplicationException(ErrorType.NOT_FOUND, "LEDGER_UNAVAILABLE", "台账或查询结果不可用，请重新查询");
    }
    public static ApplicationException denied() {
        return new ApplicationException(ErrorType.FORBIDDEN, "LEDGER_ACCESS_DENIED", "当前账号无权访问该台账或来源资料");
    }
    public static ApplicationException conflict() {
        return new ApplicationException(ErrorType.CONFLICT, "LEDGER_IDEMPOTENCY_CONFLICT", "本次请求标识已用于其他查询，请重新发起查询");
    }
}
