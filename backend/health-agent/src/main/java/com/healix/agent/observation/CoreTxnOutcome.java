package com.healix.agent.observation;

/** 假写入器或以后的数据库事务返回的结果。内核本身不连接数据库。 */
public enum CoreTxnOutcome {
    /** 头是新行，小时计数可以增加一次。 */
    COMMITTED_NEW,
    /** 头已经提交过。小时计数不加第二次。 */
    ALREADY_COMMITTED,
    /** 重试耗尽。 */
    FAILED
}
