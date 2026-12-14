/*
 * Interface definition copied from libxposed/service (Apache License 2.0):
 * https://github.com/libxposed/service
 * interface/src/main/aidl/io/github/libxposed/service/HookedProcess.aidl
 *
 * Local adaptation for the aidl compiler in build-tools 29.0.2, which does
 * not support constants inside a parcelable: the TARGET_STATE_* constants
 * (UP_TO_DATE = 0, STALE = 1, RELOADING = 2, FAILED = 3) are omitted here.
 * Field order and types are unchanged, so the wire format is identical.
 */
package io.github.libxposed.service;

/**
 * Information about a process currently hooked by this module.
 */
parcelable HookedProcess {

    /**
     * Opaque identifier assigned by the framework. Module apps must only pass this value back to
     * the service and must not infer ordering, lifetime, or process identity from it.
     */
    long targetId;

    /**
     * The process uid, provided for display and diagnostics.
     */
    int uid;

    /**
     * The process id, provided for display and diagnostics. It must not be used as target identity.
     */
    int pid;

    /**
     * The Android process name, provided for display and diagnostics.
     */
    String processName;

    /**
     * One of TARGET_STATE_*.
     */
    int state;

    /**
     * Version code of the module package loaded in this process. This is only a diagnostic value;
     * the framework may use a stronger internal code identity to determine state.
     */
    long loadedVersionCode;

}
