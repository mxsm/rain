package com.github.mxsm.rain.uid.client.exception;

import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;

/** A server response with an unsuccessful HTTP status or Rain envelope. */
public class UidServerException extends UidGenerateException {

    private final int httpStatus;
    private final String serverCode;

    public UidServerException(int httpStatus, String serverCode, String message, Throwable cause) {
        super(errorCode(serverCode), "Rain server returned HTTP " + httpStatus
            + (serverCode == null ? "" : " (" + serverCode + ")")
            + (message == null ? "" : ": " + message), cause);
        this.httpStatus = httpStatus;
        this.serverCode = serverCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getServerCode() {
        return serverCode;
    }

    private static ErrorCode errorCode(String code) {
        if (code != null) {
            try {
                ErrorCode known = ErrorCode.valueOf(code);
                if (known != ErrorCode.SUCCESS) {
                    return known;
                }
            } catch (IllegalArgumentException ignored) {
                // Preserve codes from newer servers in getServerCode().
            }
        }
        return ErrorCode.UPSTREAM_UNAVAILABLE;
    }
}
