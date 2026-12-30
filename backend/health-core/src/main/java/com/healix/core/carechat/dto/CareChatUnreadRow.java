package com.healix.core.carechat.dto;

import lombok.Getter;
import lombok.Setter;

/** 有未读的会话及其患者所在健管组，用于按员工可见范围汇总未读。 */
@Getter
@Setter
public class CareChatUnreadRow {
    private String peopleId;
    /** 未入组时为空 */
    private String careTeamId;
    private int staffUnreadCount;
}
