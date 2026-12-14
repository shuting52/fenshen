/*
 * Interface definition copied from libxposed/service (Apache License 2.0):
 * https://github.com/libxposed/service
 * interface/src/main/aidl/io/github/libxposed/service/IXposedScopeCallback.aidl
 */
package io.github.libxposed.service;

interface IXposedScopeCallback {

    oneway void onScopeRequestApproved(in List<String> approved) = 1;

    oneway void onScopeRequestFailed(String message) = 2;

}
