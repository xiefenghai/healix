package com.healix.agent.harness;

import com.healix.core.agent.enums.AgentTypeEnum;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 方法级静态工具元数据。动态可见性由 {@link AgentToolPolicy} 计算，不写在注解里。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AgentToolMeta {

    String toolCode();

    AgentTypeEnum agentType();

    /** 为 true 时方法必须带 {@code @Tool}（V2）。芯片方法为 false。 */
    boolean modelVisible() default true;

    AgentToolCategory category();

    AgentToolEffect effect();

    AgentToolDedupe dedupe() default AgentToolDedupe.NONE;

    boolean requiresPatient() default false;

    boolean requiresImage() default false;

    /** 仅 PATIENT 可用（V11）。未入组时从模型可见和直接调用中排除。 */
    boolean careModeOnly() default false;

    String missingPatientMessage() default "";

    String missingImageMessage() default "";
}
