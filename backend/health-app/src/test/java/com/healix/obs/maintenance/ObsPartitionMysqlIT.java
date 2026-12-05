package com.healix.obs.maintenance;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * 真实 MySQL 分区操作占位。
 *
 * <p>默认跳过：本批禁止在共享开发库执行 ALTER/DROP。
 * 若需实跑，须另备隔离库并设置 {@code -Dhealix.obs.partition.it=true}，
 * 且另行获得数据库执行授权——本类故意不包含连接与 DDL。
 *
 * <p>类别：真实 MySQL 集成测试（默认 skip）；生产验证未执行。
 */
class ObsPartitionMysqlIT {

    @Test
    void realPartitionDdlNotRunWithoutExplicitAuthorization() {
        Assumptions.assumeTrue(
                Boolean.getBoolean("healix.obs.partition.it"),
                "跳过：未授权真实分区 DDL（设置 -Dhealix.obs.partition.it=true 且使用隔离库后才可扩展本 IT）");
        // 授权后在此对接隔离库的 ensure/purge；当前刻意留空以免误伤共享库
        Assumptions.assumeTrue(false, "隔离库 DDL 用例尚未接线");
    }
}
