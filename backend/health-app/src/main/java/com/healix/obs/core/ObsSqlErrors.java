package com.healix.obs.core;

import java.sql.SQLException;

/** MySQL 错误码分类。不用 INSERT IGNORE 吞错。 */
public final class ObsSqlErrors {

    public static final int DUPLICATE_KEY = 1062;
    public static final int DATA_TOO_LONG = 1406;
    public static final int INCORRECT_VALUE = 1366;
    public static final int DEADLOCK = 1213;
    public static final int LOCK_WAIT_TIMEOUT = 1205;

    private ObsSqlErrors() {
    }

    public static boolean isDuplicateKey(SQLException ex) {
        if (ex.getErrorCode() == DUPLICATE_KEY) {
            return true;
        }
        String message = ex.getMessage();
        return message != null && message.contains("Duplicate entry");
    }

    public static boolean isNonRetryableDataError(SQLException ex) {
        int code = ex.getErrorCode();
        return code == DATA_TOO_LONG || code == INCORRECT_VALUE;
    }

    public static boolean isRetryable(SQLException ex) {
        if (isDuplicateKey(ex) || isNonRetryableDataError(ex)) {
            return false;
        }
        int code = ex.getErrorCode();
        if (code == DEADLOCK || code == LOCK_WAIT_TIMEOUT) {
            return true;
        }
        String state = ex.getSQLState();
        if (state != null && (state.startsWith("08") || "40001".equals(state) || "HY000".equals(state))) {
            return true;
        }
        String message = ex.getMessage();
        if (message != null) {
            String lower = message.toLowerCase();
            return lower.contains("connection")
                    || lower.contains("timeout")
                    || lower.contains("deadlock")
                    || lower.contains("communications link failure");
        }
        return false;
    }

    public static SQLException rootSql(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof SQLException sql) {
                return sql;
            }
            cur = cur.getCause();
        }
        return null;
    }
}
