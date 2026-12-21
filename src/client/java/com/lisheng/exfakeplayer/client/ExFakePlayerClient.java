package com.lisheng.exfakeplayer.client;

import net.fabricmc.api.ClientModInitializer;

/**
 * 客户端入口：注册客户端命令、自动连接/渲染自动化、远程渲染请求接收器。
 */
public class ExFakePlayerClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ClientSetup.register();
    }
}
