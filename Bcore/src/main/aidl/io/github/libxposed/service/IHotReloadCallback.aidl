/*
 * Interface definition copied from libxposed/service (Apache License 2.0):
 * https://github.com/libxposed/service
 * interface/src/main/aidl/io/github/libxposed/service/IHotReloadCallback.aidl
 */
package io.github.libxposed.service;

/**
 * Callback for asynchronous hot reload completion.
 */
interface IHotReloadCallback {

    /**
     * Called when hot reload completes or fails.
     *
     * @param status The raw hot reload status
     * @param message Optional diagnostic message; null for module-refused reloads
     */
    oneway void onHotReloadResult(int status, String message) = 1;

}
