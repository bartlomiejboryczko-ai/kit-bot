package pl.kitbot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

import java.util.Locale;

public class KitBot implements ClientModInitializer {
    private static final String CUBE_NAME = "kostkarubika";
    private static final String CHEQUE_NAME = "czek pieniężny-$5000000";
    private static final String KIT_COMMAND = "kit eda";

    // Five-minute pause between successful runs.
    private static final int COOLDOWN_TICKS = 20 * 60 * 5;
    private static final int ACTION_DELAY_TICKS = 12;
    private static final int MAX_ATTEMPTS = 3;

    private enum State {
        IDLE, WAIT_FOR_GUI,
        FIND_CUBE, WAIT_FOR_CUBE,
        FIND_CHEQUE, WAIT_FOR_CHEQUE,
        USE_CHEQUE, COOLDOWN
    }

    private static boolean enabled = false;
    private static State state = State.IDLE;
    private static int timer = 0;
    private static int attempts = 0;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("start").executes(context -> {
                enabled = true;
                state = State.IDLE;
                timer = 0;
                attempts = 0;
                context.getSource().sendFeedback(Text.literal(
                        "KitBot: uruchomiony. Użyj /stop, aby zatrzymać."
                ));
                return 1;
            }));

            dispatcher.register(ClientCommandManager.literal("stop").executes(context -> {
                enabled = false;
                state = State.IDLE;
                timer = 0;
                attempts = 0;
                context.getSource().sendFeedback(Text.literal("KitBot: zatrzymany."));
                return 1;
            }));
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (!enabled || client.player == null || client.world == null
                || client.interactionManager == null) {
            return;
        }

        if (timer > 0) {
            timer--;
            return;
        }

        switch (state) {
            case IDLE -> {
                client.player.networkHandler.sendChatCommand(KIT_COMMAND);
                state = State.WAIT_FOR_GUI;
                timer = 40;
            }

            case WAIT_FOR_GUI -> {
                if (client.currentScreen instanceof GenericContainerScreen) {
                    attempts = 0;
                    state = State.FIND_CUBE;
                    timer = ACTION_DELAY_TICKS;
                } else {
                    // The server may not have opened the kit menu.
                    state = State.IDLE;
                    timer = 100;
                }
            }

            case FIND_CUBE -> {
                if (hasInPlayerInventory(client, CUBE_NAME)) {
                    state = State.FIND_CHEQUE;
                    timer = ACTION_DELAY_TICKS;
                    break;
                }
                if (!(client.currentScreen instanceof GenericContainerScreen screen)) {
                    fail(client, "Menu zestawu zostało zamknięte.");
                    break;
                }
                if (clickKitItem(client, screen, CUBE_NAME)) {
                    state = State.WAIT_FOR_CUBE;
                    timer = ACTION_DELAY_TICKS;
                } else {
                    retryOrFail(client, "Nie znaleziono KostkaRubika w zestawie.");
                }
            }

            case WAIT_FOR_CUBE -> {
                if (hasInPlayerInventory(client, CUBE_NAME)) {
                    attempts = 0;
                    state = State.FIND_CHEQUE;
                    timer = ACTION_DELAY_TICKS;
                } else {
                    retryOrFail(client, "KostkaRubika nie trafiła do ekwipunku.");
                    if (enabled && state == State.FIND_CUBE) timer = ACTION_DELAY_TICKS;
                }
            }

            case FIND_CHEQUE -> {
                if (hasInPlayerInventory(client, CHEQUE_NAME)) {
                    state = State.USE_CHEQUE;
                    timer = ACTION_DELAY_TICKS;
                    break;
                }
                if (!(client.currentScreen instanceof GenericContainerScreen screen)) {
                    fail(client, "Menu zestawu zostało zamknięte przed odebraniem czeku.");
                    break;
                }
                if (clickKitItem(client, screen, CHEQUE_NAME)) {
                    state = State.WAIT_FOR_CHEQUE;
                    timer = ACTION_DELAY_TICKS;
                } else {
                    retryOrFail(client, "Nie znaleziono czeku w zestawie.");
                }
            }

            case WAIT_FOR_CHEQUE -> {
                if (hasInPlayerInventory(client, CHEQUE_NAME)) {
                    attempts = 0;
                    state = State.USE_CHEQUE;
                    timer = ACTION_DELAY_TICKS;
                } else {
                    retryOrFail(client, "Czek nie trafił do ekwipunku.");
                    if (enabled && state == State.FIND_CHEQUE) timer = ACTION_DELAY_TICKS;
                }
            }

            case USE_CHEQUE -> {
                if (client.currentScreen instanceof GenericContainerScreen) {
                    client.player.closeHandledScreen();
                    timer = 4;
                    state = State.USE_CHEQUE;
                    break;
                }

                if (selectCheque(client)) {
                    // Same client interaction as a right-click with the main hand.
                    client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
                    client.player.swingHand(Hand.MAIN_HAND);
                    client.player.sendMessage(Text.literal(
                            "KitBot: czek użyty. Kostka pozostaje w ekwipunku."
                    ), false);
                    state = State.COOLDOWN;
                    timer = COOLDOWN_TICKS;
                } else {
                    fail(client, "Nie udało się znaleźć czeku w ekwipunku.");
                }
            }

            case COOLDOWN -> {
                state = State.IDLE;
            }
        }
    }

    private static boolean has(ItemStack stack, String fragment) {
        if (stack.isEmpty()) return false;
        String name = stack.getName().getString().toLowerCase(Locale.ROOT);
        return name.contains(fragment.toLowerCase(Locale.ROOT));
    }

    private static boolean hasInPlayerInventory(MinecraftClient client, String fragment) {
        PlayerInventory inventory = client.player.getInventory();
        for (int i = 0; i < inventory.size(); i++) {
            if (has(inventory.getStack(i), fragment)) return true;
        }
        return false;
    }

    private static boolean clickKitItem(
            MinecraftClient client, GenericContainerScreen screen, String fragment
    ) {
        for (Slot slot : screen.getScreenHandler().slots) {
            if (slot.inventory instanceof PlayerInventory) continue;
            if (has(slot.getStack(), fragment)) {
                client.interactionManager.clickSlot(
                        screen.getScreenHandler().syncId,
                        slot.id,
                        0,
                        SlotActionType.QUICK_MOVE,
                        client.player
                );
                return true;
            }
        }
        return false;
    }

    private static boolean selectCheque(MinecraftClient client) {
        PlayerInventory inventory = client.player.getInventory();

        // Prefer a hotbar slot so the item is ready to use.
        for (int i = 0; i < 9; i++) {
            if (has(inventory.getStack(i), CHEQUE_NAME)) {
                inventory.selectedSlot = i;
                return true;
            }
        }

        // Move the cheque from the main inventory into the currently selected hotbar slot.
        for (int i = 9; i < 36; i++) {
            if (has(inventory.getStack(i), CHEQUE_NAME)) {
                client.interactionManager.clickSlot(
                        client.player.currentScreenHandler.syncId,
                        i,
                        inventory.selectedSlot,
                        SlotActionType.SWAP,
                        client.player
                );
                return true;
            }
        }
        return false;
    }

    private static void retryOrFail(MinecraftClient client, String message) {
        attempts++;
        if (attempts >= MAX_ATTEMPTS) {
            fail(client, message + " Bot zatrzymany.");
        } else {
            state = (state == State.WAIT_FOR_CUBE || state == State.FIND_CUBE)
                    ? State.FIND_CUBE : State.FIND_CHEQUE;
            timer = ACTION_DELAY_TICKS;
        }
    }

    private static void fail(MinecraftClient client, String message) {
        enabled = false;
        state = State.IDLE;
        timer = 0;
        client.player.sendMessage(Text.literal("KitBot: " + message), false);
    }
}
