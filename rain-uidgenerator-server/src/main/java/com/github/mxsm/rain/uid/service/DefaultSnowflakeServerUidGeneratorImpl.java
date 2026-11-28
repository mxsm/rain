package com.github.mxsm.rain.uid.service;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import com.github.mxsm.rain.uid.core.snowflake.AbstractSnowflakeUidGenerator;
import com.github.mxsm.rain.uid.config.SnowflakeUidGeneratorConfig;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import java.util.Optional;
import jakarta.annotation.PostConstruct;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Service;

/**
 * @author mxsm
 * @date 2022/5/1 19:43
 * @Since 1.0.0
 */
@Service("defaultSnowflakeUidGeneratorImpl")
@DependsOnDatabaseInitialization
public class DefaultSnowflakeServerUidGeneratorImpl extends AbstractSnowflakeUidGenerator {

    private static final String EPOCH_DEFAULT = "2022-05-01";

    private final SnowflakeWorkerLease lease;

    private final SnowflakeUidGeneratorConfig config;

    private final UidMetrics uidMetrics;

    private Long assignedWorker;

    public DefaultSnowflakeServerUidGeneratorImpl(SnowflakeUidGeneratorConfig config,
        SnowflakeWorkerLease lease, UidMetrics uidMetrics) {
        super(Optional.ofNullable(config.getEpoch()).orElse(EPOCH_DEFAULT), config.isTimeBitsSecond(),
            config.getTimestampBits(), config.getMachineIdBits(), config.getSequenceBits(),
            config.getMaxBackwardMillis());
        this.config = config;
        this.lease = lease;
        this.uidMetrics = uidMetrics;
    }

    @PostConstruct
    private void init() {
        validateClockAtStartup();
        Long requested = requestedWorker();
        long maximum = Optional.ofNullable(config.getManagedMaxId()).orElse(getBitsAllocator().getMaxMachineId());
        validateMachineId(maximum);
        String key = StringUtils.trimToNull(config.getNodeKey());
        if (key != null && !key.matches("[a-zA-Z0-9._:-]{1,150}")) {
            throw new IllegalArgumentException("Invalid Snowflake node-key");
        }
        if (key != null && !key.matches("legacy:[0-9]+:[0-9]+")) {
            key = "node:" + key;
        }
        assignedWorker = lease.start(requested, key, config.getManagedMinId(), maximum, config.getLeaseMillis());
        initializeTimeWindow(lease.previousTimeWindow(layoutKey()), lease::reserveThrough);
        getBitsAllocator().setMachineId(assignedWorker);
        uidMetrics.setWorkerId(assignedWorker);
    }

    @Override
    public long getUID() {
        lease.assertOwned();
        long uid = super.getUID();
        lease.assertOwned();
        return uid;
    }

    @Override
    public long getMachineId() {
        Long worker = assignedWorker == null ? requestedWorker() : assignedWorker;
        if (worker == null) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Snowflake worker has not been claimed");
        }
        return worker;
    }

    private Long requestedWorker() {
        if (config.getMachineId() != null) {
            return validateMachineId(config.getMachineId());
        }
        if (config.isContainer()) {
            return validateMachineId(parsePodOrdinal(config.getPodName()));
        }
        return null;
    }

    @Override
    protected void onClockMovedBackwards(long rollbackMillis) {
        super.onClockMovedBackwards(rollbackMillis);
        uidMetrics.recordClockRollback();
    }

    private long validateMachineId(long machineId) {
        if (machineId < 0 || machineId > getBitsAllocator().getMaxMachineId()) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "machine id " + machineId + " is outside 0-" + getBitsAllocator().getMaxMachineId());
        }
        return machineId;
    }

    private long parsePodOrdinal(String podName) {
        if (StringUtils.isBlank(podName)) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "mxsm.uid.snowflake.pod-name must be configured for container deployment");
        }
        int dashIndex = podName.lastIndexOf('-');
        if (dashIndex < 0 || dashIndex == podName.length() - 1) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "Unable to parse StatefulSet ordinal from pod name: " + podName);
        }
        try {
            return Long.parseLong(podName.substring(dashIndex + 1));
        } catch (NumberFormatException ex) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "Unable to parse StatefulSet ordinal from pod name: " + podName, ex);
        }
    }

}
