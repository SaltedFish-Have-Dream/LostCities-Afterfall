package mcjty.lostcities.setup;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.gui.GuiLCConfig;
import mcjty.lostcities.gui.LostCitySetup;
import mcjty.lostcities.varia.ComponentFactory;
import mcjty.lostcities.worldgen.LostCityFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

public class ClientEventHandlers {

    private Button lostCitiesButton = null;

    private final static ResourceLocation txt = new ResourceLocation(LostCities.MODID, "textures/gui/configicon.png");

    /** 仅在创建世界的“更多”页显示城市配置按钮和图标。 */
    @SubscribeEvent
    public void onGuiDraw(ScreenEvent.Render event) {
        if (event.getScreen() instanceof CreateWorldScreen screen && lostCitiesButton != null) {
            lostCitiesButton.visible = screen.tabManager.getCurrentTab() instanceof CreateWorldScreen.MoreTab;
            if (lostCitiesButton.visible) {
                event.getGuiGraphics().blit(txt, screen.width - 100, 60, 70, 70, 256, 256, 256, 256, 256, 256);
            }
        }
    }

    /** 创建配置入口，关闭配置时返回当前的创建世界界面。 */
    @SubscribeEvent
    public void onGuiPost(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof CreateWorldScreen screen) {
            lostCitiesButton = Button.builder(ComponentFactory.literal("Cities"), button ->
                    Minecraft.getInstance().setScreen(new GuiLCConfig(screen)))
                    .bounds(screen.width - 100, 40, 70, 20).build();
            lostCitiesButton.visible = false;
            event.addListener(lostCitiesButton);
        }
    }

    /** 离开世界时清理客户端设置，并使缓存的维度信息失效。 */
    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        LostCitySetup.CLIENT_SETUP.reset();
        Config.reset();
        LostCityFeature.globalDimensionInfoDirtyCounter++;
    }
}
