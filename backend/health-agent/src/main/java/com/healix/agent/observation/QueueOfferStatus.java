package com.healix.agent.observation;

public enum QueueOfferStatus {
    ACCEPTED,
    /** 对应队列已满。零等待 offer 失败，原因就是这一种。 */
    REJECTED_FULL,
    /** 成功明细未被抽中。不进入采样队列，也不计 dropped_sample。 */
    NOT_SAMPLED,
    /** 进程已退出，拒绝新事件。不计入队列满丢弃。 */
    REJECTED_SHUTDOWN
}
