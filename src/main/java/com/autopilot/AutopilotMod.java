package com.autopilot;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AutopilotMod implements ModInitializer {
   public static final String MOD_ID = "autopilot";
   public static final Logger LOGGER = LoggerFactory.getLogger("autopilot");

   @Override
   public void onInitialize() {
      LOGGER.info("[AutoPilot] 模组已初始化（Minecraft 26.3 / Fabric）。");
   }

   public static Identifier id(String path) {
      return Identifier.fromNamespaceAndPath("autopilot", path);
   }
}
