package com.notonline.android;

interface IShizukuFirewallService {
    void destroy() = 16777114;
    String checkCapability() = 1;
    String runCommands(in String[] commands) = 2;
    String syncScheduleDaemon(String scheduleTab, int initialStateId, in String[] currentPackages, in String[] statePackagesCsv) = 3;
    String stopScheduleDaemon(in String[] keepBlockedPackages) = 4;
}
