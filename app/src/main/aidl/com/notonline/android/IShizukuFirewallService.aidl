package com.notonline.android;

interface IShizukuFirewallService {
    void destroy() = 16777114;
    String checkCapability() = 1;
    String runCommands(in String[] commands) = 2;
}
