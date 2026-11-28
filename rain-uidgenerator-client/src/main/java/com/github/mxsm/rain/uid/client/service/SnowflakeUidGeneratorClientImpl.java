package com.github.mxsm.rain.uid.client.service;

import com.github.mxsm.rain.uid.client.Config;
import com.github.mxsm.rain.uid.client.Http2Requester;
import com.github.mxsm.rain.uid.client.exception.ClientHttpRequestException;
import com.github.mxsm.rain.uid.core.common.SnowflakeUidParsedResult;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.SnowflakeUidGenerator;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import com.github.mxsm.rain.uid.core.exception.UidUnavailableException;
import com.github.mxsm.rain.uid.core.snowflake.AbstractSnowflakeUidGenerator;


/**
 * @author mxsm
 * @date 2022/5/3 16:45
 * @Since 1.0.0
 */
public class SnowflakeUidGeneratorClientImpl extends AbstractSnowflakeUidGenerator implements SnowflakeUidGenerator {

    public static final String SNOWFLAKE_UDI_PATH = "/api/v1/snowflake/uid";

    private Config config;

    private LocalSnowflakeState state;
    private boolean closed;

    private boolean snowflakeUidFromRemote;

    public SnowflakeUidGeneratorClientImpl(Config config) {
        super(config.getEpoch(), config.isTimeBitsSecond(), config.getTimestampBits(), config.getMachineIdBits(),
            config.getSequenceBits(), config.getMaxBackwardMillis());
        this.config = config;
        this.snowflakeUidFromRemote = config.isSnowflakeUidFromRemote();
        if (!snowflakeUidFromRemote) {
            validateClockAtStartup();
            long worker = getMachineId();
            getBitsAllocator().setMachineId(worker);
            state = LocalSnowflakeState.open(config.getSnowflakeStateDirectory(), worker, layoutKey());
            initializeTimeWindow(state.reservedThrough(), state::reserve);
        }
    }

    @Override
    public long getMachineId() {
        Long configuredMachineId = config.getMachineId();
        if (configuredMachineId != null) {
            return validateMachineId(configuredMachineId);
        }
        if (config.isContainer()) {
            return validateMachineId(parsePodOrdinal(config.getPodName()));
        }
        throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
            "Local snowflake machineId must be configured, or container podName must contain a StatefulSet ordinal");
    }

    /**
     * Get a unique ID for snowflake
     *
     * @return UID
     * @throws UidGenerateException
     */
    @Override
    public long getUID() throws UidGenerateException {
        return snowflakeUidFromRemote ? getUidFromRemote() : nextLocalId();
    }

    private synchronized long nextLocalId() {
        if (closed) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE, "Offline Snowflake worker is closed");
        }
        return super.getUID();
    }

    public synchronized void shutdown() {
        closed = true;
        if (state != null) {
            state.close();
        }
    }

    public long getUidFromRemote() {
        try {
            String content = Http2Requester.executePOST(config, SNOWFLAKE_UDI_PATH);
            return SdkResponseReader.readId(content);
        } catch (ClientHttpRequestException ex) {
            throw SdkResponseReader.requestFailure(ex);
        } catch (Exception e) {
            if (e instanceof UidGenerateException uidGenerateException) {
                throw uidGenerateException;
            }
            throw new UidGenerateException("Get Uid from remote [URL=" + SNOWFLAKE_UDI_PATH + "] error", e);
        }
    }

    @Override
    public SnowflakeUidParsedResult parseUID(long uid) {
        if (!snowflakeUidFromRemote) {
            return parseLocally(uid);
        }
        try {
            String response = Http2Requester.executeGET(config, "/api/v1/snowflake/parse/" + uid);
            return SdkResponseReader.readParsedUid(response, uid);
        } catch (ClientHttpRequestException ex) {
            throw SdkResponseReader.requestFailure(ex);
        }
    }

    public SnowflakeUidParsedResult parseLocally(long uid) {
        return super.parseUID(uid);
    }

    private long validateMachineId(long machineId) {
        if (machineId < 0 || machineId > getBitsAllocator().getMaxMachineId()) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "machineId " + machineId + " is outside 0-" + getBitsAllocator().getMaxMachineId());
        }
        return machineId;
    }

    private long parsePodOrdinal(String podName) {
        if (podName == null || podName.isBlank()) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "podName must be configured for local snowflake container mode");
        }
        int dashIndex = podName.lastIndexOf('-');
        if (dashIndex < 0 || dashIndex == podName.length() - 1) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "Unable to parse StatefulSet ordinal from podName: " + podName);
        }
        try {
            return Long.parseLong(podName.substring(dashIndex + 1));
        } catch (NumberFormatException ex) {
            throw new UidUnavailableException(ErrorCode.WORKER_ID_UNAVAILABLE,
                "Unable to parse StatefulSet ordinal from podName: " + podName, ex);
        }
    }
}
