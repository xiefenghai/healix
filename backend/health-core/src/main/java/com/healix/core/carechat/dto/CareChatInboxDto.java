package com.healix.core.carechat.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

/** B 端沟通收件箱（按健管组分组）。 */
@Getter
@Setter
public class CareChatInboxDto {
    private int totalUnread;
    private int patientWithUnread;
    /** 当前员工是否可看全机构（管理员） */
    private boolean orgWide;
    /** 当前员工是否属于至少一个有效健管组 */
    private boolean joinedTeam;
    /** 最近沟通过的患者（有消息，按 lastMessageAt 倒序） */
    private List<PatientItem> recent = new ArrayList<>();
    private List<Group> groups = new ArrayList<>();

    @Getter
    @Setter
    public static class Group {
        private String careTeamId;
        private String careTeamName;
        /** 当前员工是否属于该组 */
        private boolean mine;
        private int unreadCount;
        private int patientCount;
        private List<PatientItem> patients = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class PatientItem {
        private String peopleId;
        private String displayName;
        /** 性别与生日，供前端匹配患者默认头像 */
        private String gender;
        private LocalDate birthday;
        private String careTeamId;
        private String careTeamName;
        private boolean patientLinked;
        private boolean hasThread;
        private int staffUnreadCount;
        private String lastMessagePreview;
        private String lastSenderType;
        /** 最后一条消息由机构侧发出时的发送员工；患者发出时为空 */
        private String lastSenderStaffId;
        private String lastSenderName;
        private LocalDateTime lastMessageAt;
    }
}
