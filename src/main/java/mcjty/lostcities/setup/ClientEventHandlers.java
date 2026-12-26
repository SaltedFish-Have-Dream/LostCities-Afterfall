package mcjty.lostcities.setup;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.gui.GuiLCConfig;
import mcjty.lostcities.gui.LostCitySetup;
import mcjty.lostcities.varia.ComponentFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.lang.ref.WeakReference;

public class ClientEventHandlers {

    // 界面负责持有按钮。事件总线不能经按钮回调长期保留创建界面及其数据包。
    private WeakReference<Button> lostCitiesButton = new WeakReference<>(null);

    private final static ResourceLocation txt = new ResourceLocation(LostCities.MODID, "textures/gui/configicon.png");

    /** 仅在创建世界的“更多”页显示城市配置按钮和图标。 */
    @SubscribeEvent
    public void onGuiDraw(ScreenEvent.Render event) {
        if (!(event.getScreen() instanceof CreateWorldScreen screen)) return;
        // 从配置页返回时原界面可能只重新布局，不会再次触发 Init.Post。
        Button button = lostCitiesButton.get();
        if (button == null) return;
        button.visible = screen.tabManager.getCurrentTab() instanceof CreateWorldScreen.MoreTab;
        if (button.visible) {
            event.getGuiGraphics().blit(txt, screen.width - 100, 60, 70, 70, 256, 256, 256, 256, 256, 256);
        }
    }

    /** 创建配置入口，关闭配置时返回当前的创建世界界面。 */
    @SubscribeEvent
    public void onGuiPost(ScreenEvent.Init.Post event) {
        if (event.getScreen() instanceof CreateWorldScreen screen) {
            Button cities = Button.builder(ComponentFactory.literal("Cities"), button ->
                    Minecraft.getInstance().setScreen(new GuiLCConfig(screen)))
                    .bounds(screen.width - 100, 40, 70, 20).build();
            cities.visible = false;
            event.addListener(cities);
            lostCitiesButton = new WeakReference<>(cities);
        }
    }

    /** 仅清理本地客户端选择。局域网访客离开时，主机仍在使用服务端配置。 */
    @SubscribeEvent
    public void onPlayerLoggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        LostCitySetup.CLIENT_SETUP.reset();
    }
}
