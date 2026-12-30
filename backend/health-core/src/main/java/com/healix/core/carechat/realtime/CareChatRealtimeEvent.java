package com.healix.core.carechat.realtime;

import com.healix.core.carechat.dto.CareChatMessageDto;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 沟通实时事件：未读变更 / 新消息。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class CareChatRealtimeEvent {

    public static final String TYPE_UNREAD = "unread";
    public static final String TYPE_MESSAGE = "message";
    public static final String TYPE_READ = "read";
    /** 消息已提取入档，只推给健管侧。 */
    public static final String TYPE_EXTRACTED = "extracted";

    private String type;
    private String tenantId;
    private String orgId;
    private String peopleId;
    private String threadId;
    /** 接收员工可见范围内的机构侧未读合计（B 侧栏），推送前按员工分别填充 */
    private long staffUnreadTotal;
    /** 该会话机构侧未读 */
    private int staffUnreadCount;
    /** 该会话患者侧未读 */
    private int patientUnreadCount;
    private CareChatMessageDto message;
    /** extracted 事件涉及的消息 */
    private List<String> messageIds;
    /** C 端需唤醒的账号（people 绑定的全部 account） */
    @Builder.Default
    private List<String> patientAccountIds = new ArrayList<>();
}
