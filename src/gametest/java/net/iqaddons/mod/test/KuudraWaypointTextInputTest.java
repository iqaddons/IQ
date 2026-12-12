package net.iqaddons.mod.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.iqaddons.mod.screen.nano.IqNanoKuudraWaypointsScreen;
import net.minecraft.client.input.CharacterEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/** Guards the SDL text-input lifecycle used by the Kuudra waypoint editor. */
public final class KuudraWaypointTextInputTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        AtomicBoolean complete = new AtomicBoolean();
        context.setScreen(() -> new IqNanoKuudraWaypointsScreen(null));
        context.waitTicks(2);
        context.runOnClient(client -> {
            try {
                IqNanoKuudraWaypointsScreen screen =
                        (IqNanoKuudraWaypointsScreen) client.gui.screen();
                Method beginRename = IqNanoKuudraWaypointsScreen.class
                        .getDeclaredMethod("beginSubcategoryRename", String.class);
                beginRename.setAccessible(true);
                beginRename.invoke(screen, "Before");

                if (!screen.isInputCaptured()) {
                    throw new AssertionError("Waypoint rename did not capture keyboard input");
                }

                Field enabledField = client.textInputManager().getClass()
                        .getDeclaredField("textInputEnabled");
                enabledField.setAccessible(true);
                if (!enabledField.getBoolean(client.textInputManager())) {
                    throw new AssertionError("Waypoint rename did not start SDL text input");
                }

                screen.charTyped(new CharacterEvent('X'));
                Field renameTextField = IqNanoKuudraWaypointsScreen.class
                        .getDeclaredField("renameText");
                renameTextField.setAccessible(true);
                if (!"BeforeX".contentEquals((StringBuilder) renameTextField.get(screen))) {
                    throw new AssertionError("Waypoint rename did not record typed text");
                }

                screen.removed();
                if (enabledField.getBoolean(client.textInputManager())) {
                    throw new AssertionError("Waypoint screen kept SDL text input active after removal");
                }
                complete.set(true);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Could not inspect waypoint text input", e);
            }
        });
        context.waitFor(client -> complete.get());
        context.setScreen(() -> null);
    }
}
