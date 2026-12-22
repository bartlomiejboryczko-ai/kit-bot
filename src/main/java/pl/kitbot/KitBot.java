package pl.kitbot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

import java.util.Locale;

public class KitBot implements ClientModInitializer {
    private static final String KIT_COMMAND = "kit";

    // Odbiór co równo 5 minut (liczone od startu poprzedniego odbioru).
    private static final int CYCLE_TICKS = 20 * 60 * 5;
    private static final int STEP_DELAY = 12;   // przerwa między kliknięciami (ticki)
    private static final int MAX_ATTEMPTS = 3;

    private enum Step {
        IDLE, SEND, WAIT_MENU, WAIT_KIT, CLAIM, TAKE_CUBE, TAKE_CHEQUE, FINISH, USE
    }

    private static boolean enabled = false;
    private static Step step = Step.IDLE;
    private static int timer = 0;        // przerwa między krokami
    private static int untilNext = 0;    // ticki do następnego odbioru
    private static int attempts = 0;
    private static int takeTries = 0;
    private static int useTries = 0;
    private static int cubeBase = 0;
    private static int chequeBase = 0;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("start").executes(context -> {
                enabled = true;
                step = Step.IDLE;
                timer = 0;
                untilNext = 0;   // pierwszy odbiór od razu
                attempts = 0;
                context.getSource().sendFeedback(Text.literal(
                        "KitBot: uruchomiony. Użyj /stop, aby zatrzymać."));
                return 1;
            }));

            dispatcher.register(ClientCommandManager.literal("stop").executes(context -> {
                enabled = false;
                step = Step.IDLE;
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
        if (untilNext > 0) untilNext--;
        if (timer > 0) {
            timer--;
            return;
        }

        GenericContainerScreen gui = client.currentScreen instanceof GenericContainerScreen g ? g : null;
        String title = gui != null ? gui.getTitle().getString().toLowerCase(Locale.ROOT) : "";
        boolean menuScreen = gui != null && title.contains("zestawy");   // lista zestawów
        boolean kitScreen = gui != null && !menuScreen;                  // "Startowy zestaw"

        switch (step) {
            case IDLE -> {
                if (untilNext <= 0) {
                    untilNext = CYCLE_TICKS;
                    step = Step.SEND;
                }
            }

            case SEND -> {
                client.player.networkHandler.sendChatCommand(KIT_COMMAND);
                step = Step.WAIT_MENU;
                timer = 40;
            }

            case WAIT_MENU -> {
                if (menuScreen) {
                    // Prawy przycisk myszy na bedrocku.
                    Slot bedrock = findKitSlot(gui, KitBot::isBedrock);
                    if (bedrock == null) {
                        fail(client, "Nie znaleziono bedrocka w menu zestawów.");
                        break;
                    }
                    client.interactionManager.clickSlot(gui.getScreenHandler().syncId,
                            bedrock.id, 1, SlotActionType.PICKUP, client.player);
                    step = Step.WAIT_KIT;
                    timer = STEP_DELAY * 2;
                } else if (kitScreen) {
                    step = Step.CLAIM;
                    timer = STEP_DELAY;
                } else {
                    retry(client, "Menu /kit się nie otworzyło.");
                }
            }

            case WAIT_KIT -> {
                if (kitScreen) {
                    attempts = 0;
                    step = Step.CLAIM;
                    timer = STEP_DELAY;
                } else if (menuScreen) {
                    attempts++;
                    if (attempts >= MAX_ATTEMPTS) {
                        fail(client, "Zestaw z bedrockiem się nie otworzył.");
                    } else {
                        step = Step.WAIT_MENU;
                        timer = STEP_DELAY;
                    }
                } else {
                    retry(client, "Menu zestawu zostało zamknięte.");
                }
            }

            case CLAIM -> {
                if (!kitScreen) {
                    retry(client, "Menu zestawu zostało zamknięte.");
                    break;
                }
                cubeBase = count(client, KitBot::isCube);
                chequeBase = count(client, KitBot::isCheque);
                takeTries = 0;
                // Zielony barwnik "Odbierz zestaw" (jeśli jest w menu).
                Slot claim = findKitSlot(gui, KitBot::isClaimButton);
                if (claim != null) {
                    client.interactionManager.clickSlot(gui.getScreenHandler().syncId,
                            claim.id, 0, SlotActionType.PICKUP, client.player);
                }
                step = Step.TAKE_CUBE;
                timer = STEP_DELAY * 2;
            }

            case TAKE_CUBE -> {
                if (count(client, KitBot::isCube) > cubeBase || !kitScreen || takeTries >= 3) {
                    takeTries = 0;
                    step = Step.TAKE_CHEQUE;
                    timer = STEP_DELAY;
                    break;
                }
                Slot cube = findKitSlot(gui, KitBot::isCube);
                if (cube == null) {
                    takeTries = 3;   // nie ma go w menu, przechodzimy dalej
                    break;
                }
                clickTake(client, gui, cube, takeTries);
                takeTries++;
                timer = STEP_DELAY;
            }

            case TAKE_CHEQUE -> {
                if (count(client, KitBot::isCheque) > chequeBase || !kitScreen || takeTries >= 3) {
                    takeTries = 0;
                    step = Step.FINISH;
                    timer = STEP_DELAY;
                    break;
                }
                Slot cheque = findKitSlot(gui, KitBot::isCheque);
                if (cheque == null) {
                    takeTries = 3;
                    break;
                }
                clickTake(client, gui, cheque, takeTries);
                takeTries++;
                timer = STEP_DELAY;
            }

            case FINISH -> {
                if (gui != null) {
                    client.player.closeHandledScreen();
                }
                useTries = 0;
                step = Step.USE;
                timer = 8;
            }

            case USE -> {
                useCheque(client);
            }
        }
    }

    // Kolejne próby kliknięcia: lewy, shift+lewy, prawy.
    private static void clickTake(MinecraftClient client, GenericContainerScreen gui, Slot slot, int tryNo) {
        int syncId = gui.getScreenHandler().syncId;
        switch (tryNo) {
            case 0 -> client.interactionManager.clickSlot(syncId, slot.id, 0, SlotActionType.PICKUP, client.player);
            case 1 -> client.interactionManager.clickSlot(syncId, slot.id, 0, SlotActionType.QUICK_MOVE, client.player);
            default -> client.interactionManager.clickSlot(syncId, slot.id, 1, SlotActionType.PICKUP, client.player);
        }
    }

    // Bierze czek do ręki i od razu klika nim prawym przyciskiem.
    private static void useCheque(MinecraftClient client) {
        PlayerInventory inv = client.player.getInventory();
        useTries++;
        if (useTries > 6) {
            client.player.sendMessage(Text.literal("KitBot: nie udało się użyć czeku."), false);
            step = Step.IDLE;
            return;
        }

        if (isCheque(inv.getStack(inv.selectedSlot))) {
            client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
            client.player.swingHand(Hand.MAIN_HAND);
            boolean cube = count(client, KitBot::isCube) > 0;
            client.player.sendMessage(Text.literal("KitBot: czek użyty, kostka w ekwipunku: "
                    + (cube ? "TAK" : "NIE") + ". Następny odbiór za 5 min."), false);
            attempts = 0;
            step = Step.IDLE;
            return;
        }

        for (int i = 0; i < 9; i++) {
            if (isCheque(inv.getStack(i))) {
                inv.selectedSlot = i;
                timer = 3;
                return;
            }
        }
        for (int i = 9; i < 36; i++) {
            if (isCheque(inv.getStack(i))) {
                client.interactionManager.clickSlot(client.player.currentScreenHandler.syncId,
                        i, inv.selectedSlot, SlotActionType.SWAP, client.player);
                timer = 6;
                return;
            }
        }
        client.player.sendMessage(Text.literal("KitBot: czek nie trafił do ekwipunku."), false);
        step = Step.IDLE;
    }

    // ---- rozpoznawanie itemów ----

    private static String name(ItemStack s) {
        return s.getName().getString().toLowerCase(Locale.ROOT).replace(" ", "");
    }

    private static boolean isBedrock(ItemStack s) {
        return !s.isEmpty() && (s.isOf(Items.BEDROCK) || name(s).contains("edycj"));
    }

    // Zielony barwnik "Odbierz zestaw".
    private static boolean isClaimButton(ItemStack s) {
        if (s.isEmpty()) return false;
        return s.isOf(Items.LIME_DYE) || s.isOf(Items.GREEN_DYE) || name(s).contains("odbierz");
    }

    // "Kostka rubika" – głowa gracza.
    private static boolean isCube(ItemStack s) {
        return !s.isEmpty() && name(s).contains("rubik");
    }

    // "Czek pieniężny - $5000000.00" – papier.
    private static boolean isCheque(ItemStack s) {
        return !s.isEmpty() && s.isOf(Items.PAPER) && name(s).contains("czek");
    }

    // ---- pomocnicze ----

    private interface Matcher {
        boolean test(ItemStack stack);
    }

    private static Slot findKitSlot(GenericContainerScreen gui, Matcher matcher) {
        for (Slot slot : gui.getScreenHandler().slots) {
            if (slot.inventory instanceof PlayerInventory) continue;
            if (matcher.test(slot.getStack())) return slot;
        }
        return null;
    }

    private static int count(MinecraftClient client, Matcher matcher) {
        int total = 0;
        PlayerInventory inv = client.player.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (matcher.test(s)) total += s.getCount();
        }
        return total;
    }

    private static void retry(MinecraftClient client, String message) {
        attempts++;
        if (attempts >= MAX_ATTEMPTS) {
            fail(client, message + " Bot zatrzymany.");
        } else {
            step = Step.SEND;
            timer = 100;
        }
    }

    private static void fail(MinecraftClient client, String message) {
        enabled = false;
        step = Step.IDLE;
        timer = 0;
        attempts = 0;
        client.player.sendMessage(Text.literal("KitBot: " + message), false);
    }
}
