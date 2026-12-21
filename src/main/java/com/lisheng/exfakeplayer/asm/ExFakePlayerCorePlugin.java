package com.lisheng.exfakeplayer.asm;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

import java.util.Map;

/**
 * 1.12.2 核心插件入口：仅用于在类加载期改写 {@code MinecraftServer} 以支持 tick 时间控制
 * （freeze/step/sprint/rate）。不依赖 Mixin；dev 通过 fml.coreMods.load 加载，生产通过 jar
 * MANIFEST 的 {@code FMLCorePlugin} 声明加载。
 */
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.TransformerExclusions({"com.lisheng.exfakeplayer.asm."})
public final class ExFakePlayerCorePlugin implements IFMLLoadingPlugin {

    @Override
    public String[] getASMTransformerClass() {
        return new String[]{"com.lisheng.exfakeplayer.asm.MinecraftServerTransformer"};
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
