package devilsknife;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifierSlot;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;

public class DevilsKnifeMod implements ModInitializer {
    private static final Map<UUID, Long> FIRST = new HashMap<>();
    private static final Map<UUID, Integer> SPADES_USED = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            Effects.tick();
            Chaos.passives(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            Effects.clear(server);
            Chaos.clear();
            FIRST.clear();
            SPADES_USED.clear();
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> Chaos.onHit(entity, source));

        UseItemCallback.EVENT.register((player, world, hand) -> click(player, hand));
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> click(player, hand));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> click(player, hand));

        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(
                CommandManager.literal("devilsknife").requires(s -> s.hasPermissionLevel(2)).executes(ctx -> {
                    ServerPlayerEntity player = ctx.getSource().getPlayerOrThrow();
                    player.getInventory().offerOrDrop(createKnife());
                    return 1;
                })));
    }

    private static ActionResult click(PlayerEntity player, Hand hand) {
        if (hand != Hand.MAIN_HAND || !(player instanceof ServerPlayerEntity p) || !p.isSneaking() || p.isSpectator()) {
            return ActionResult.PASS;
        }
        Mode mode = modeOf(p.getMainHandStack());
        if (mode == null) return ActionResult.PASS;
        Chaos.activate(p, mode);
        return ActionResult.SUCCESS;
    }

    private static ItemStack createKnife() {
        ItemStack stack = new ItemStack(Items.IRON_HOE);
        stack.set(DataComponentTypes.ITEM_MODEL, Identifier.of("devilsknife", "devilsknife"));
        stack.set(DataComponentTypes.ATTRIBUTE_MODIFIERS, AttributeModifiersComponent.builder()
                .add(EntityAttributes.ATTACK_DAMAGE, new EntityAttributeModifier(Identifier.of("devilsknife", "damage"),
                        5.0, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.ATTACK_SPEED, new EntityAttributeModifier(Identifier.of("devilsknife", "speed"),
                        -2.4, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.MAINHAND)
                .build());
        setMode(stack, Mode.HEART);
        return stack;
    }

    private static void setMode(ItemStack stack, Mode mode) {
        NbtCompound nbt = new NbtCompound();
        nbt.putString("devilsknife_mode", mode.name());
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        stack.set(DataComponentTypes.CUSTOM_NAME, Text.literal("DevilsKnife [" + mode.label + "]")
                .styled(s -> s.withColor(mode.color).withItalic(false)));
        stack.set(DataComponentTypes.LORE, new LoreComponent(List.of(
                Text.literal("F: " + mode.ability).formatted(Formatting.GRAY),
                Text.literal("Sneak + Right-click: " + mode.chaosName()).formatted(Formatting.GRAY),
                Text.literal("Sneak + F: change mode").formatted(Formatting.DARK_GRAY))));
    }

    static Mode modeOf(ItemStack stack) {
        if (!stack.isOf(Items.IRON_HOE)) return null;
        NbtComponent data = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (data == null) return null;
        String name = data.copyNbt().getString("devilsknife_mode");
        for (Mode m : Mode.values()) if (m.name().equals(name)) return m;
        return null;
    }

    /** Returns true if the swap should be cancelled. */
    public static boolean onSwapKey(ServerPlayerEntity player) {
        ItemStack stack = player.getMainHandStack();
        Mode mode = modeOf(stack);
        if (mode == null || player.isSpectator()) return false;
        UUID id = player.getUuid();
        if (player.isSneaking()) {
            if (SPADES_USED.remove(id) != null) startCooldown(id);
            Mode next = mode.next();
            setMode(stack, next);
            player.sendMessage(Text.literal("Mode: " + next.label + " (" + next.ability + ")").formatted(next.color), true);
            return true;
        }
        long left = FIRST.getOrDefault(id, 0L) - System.currentTimeMillis();
        if (left > 0) {
            player.sendMessage(Text.literal("Cooldown: " + (left + 999) / 1000 + "s").formatted(Formatting.RED), true);
            return true;
        }
        switch (mode) {
            case HEART -> { Effects.heartBombs(player); startCooldown(id); }
            case CLUB -> {
                if (Effects.clubAttack(player)) startCooldown(id);
                else player.sendMessage(Text.literal("Look at a block in range"), true);
            }
            case SPADE -> {
                Effects.spades(player);
                int used = SPADES_USED.merge(id, 1, Integer::sum);
                player.sendMessage(Text.literal("Spade volleys left: " + (3 - used)).formatted(mode.color), true);
                if (used >= 3) { SPADES_USED.remove(id); startCooldown(id); }
            }
            case DIAMOND -> { Effects.diamondKnives(player); startCooldown(id); }
        }
        return true;
    }

    private static void startCooldown(UUID id) {
        FIRST.put(id, System.currentTimeMillis() + 120_000);
    }
}
