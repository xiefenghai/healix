package com.healix.obs.maintenance;

import com.healix.obs.ObservationWriteSupport;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.Optional;

/**
 * 维护任务运行时依赖。观测池未就绪时任务跳过，不影响业务。
 */
public final class ObsMaintenanceSupport {

    private final ObservationWriteSupport writeSupport;
    private final Clock clock;
    private final ObsPartitionStore store;

    private final boolean testBypassWriteSupport;

    public ObsMaintenanceSupport(ObservationWriteSupport writeSupport, Clock clock) {
        this.writeSupport = writeSupport;
        this.clock = clock;
        Optional<DataSource> ds = writeSupport.dataSource();
        this.store = ds.map(JdbcObsPartitionStore::new).orElse(null);
        this.testBypassWriteSupport = false;
    }

    /** 测试注入：绕过观测池 READY 检查，仅验证任务逻辑。 */
    public static ObsMaintenanceSupport forTest(ObsPartitionStore store, Clock clock) {
        return new ObsMaintenanceSupport(ObservationWriteSupport.disabled(), clock, store, true);
    }

    private ObsMaintenanceSupport(
            ObservationWriteSupport writeSupport, Clock clock, ObsPartitionStore store, boolean testBypass) {
        this.writeSupport = writeSupport;
        this.clock = clock;
        this.store = store;
        this.testBypassWriteSupport = testBypass;
    }

    public boolean ready() {
        if (testBypassWriteSupport) {
            return store != null;
        }
        return writeSupport.state() == ObservationWriteSupport.State.READY && store != null;
    }

    public String notReadyReason() {
        return writeSupport.degradeReason().orElse(writeSupport.state().name());
    }

    public Clock clock() {
        return clock;
    }

    public ObsPartitionStore store() {
        return store;
    }

    public ObsPartitionEnsureService ensureService() {
        return new ObsPartitionEnsureService(store, clock);
    }

    public ObsPartitionPurgeService purgeService() {
        return new ObsPartitionPurgeService(store, clock);
    }
}
