package devilsknife;

import java.util.*;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Second abilities and passives. */
final class Chaos {
    private static final Map<UUID, Long> CHAOS_READY = new HashMap<>();
    private static final Map<UUID, Long> CAROUSEL_READY = new HashMap<>();
    private static final Map<UUID, Orbit> ORBITS = new HashMap<>();

    private static final class Orbit {
        final List<Entity> scythes = new ArrayList<>();
        int nextLaunch;
    }

    static void clear() {
        CHAOS_READY.clear();
        CAROUSEL_READY.clear();
        ORBITS.clear();
    }

    static void activate(ServerPlayerEntity owner, Mode mode) {
        long now = System.currentTimeMillis();
        long left = CHAOS_READY.getOrDefault(owner.getUuid(), 0L) - now;
        if (left > 0) {
            // the click that just activated it can fire a second time
            if (left > 359_000) return;
            long s = (left + 999) / 1000;
            owner.sendMessage(Text.literal(String.format("%s cooldown: %d:%02d", mode.chaosName(), s / 60, s % 60))
                    .formatted(Formatting.RED), true);
            return;
        }
        CHAOS_READY.put(owner.getUuid(), now + 360_000);
        owner.sendMessage(Text.literal(mode.chaosName() + "!").formatted(mode.color), true);
        sound(owner, SoundEvents.ENTITY_WITHER_SPAWN, 0.5f, 1.6f);
        if (mode.usesFinalChaos()) finalChaos(owner);
        else scytheChaos(owner);
    }

    private static void sound(Entity at, SoundEvent sound, float volume, float pitch) {
        at.getWorld().playSound(null, at.getX(), at.getY(), at.getZ(), sound, SoundCategory.PLAYERS, volume, pitch);
    }

    private static void resist(ServerPlayerEntity p) {
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, 30, 0, true, false, true));
    }

    private static void finalChaos(ServerPlayerEntity owner) {
        Effects.repeat(t -> {
            if (t >= 800 || !Effects.alive(owner)) return false;
            ServerWorld world = owner.getServerWorld();
            if (t % 10 == 0) {
                resist(owner);
                Effects.heartBomb(world, owner, around(owner));
            }
            if (t % 60 == 0) Effects.clubBomb(world, owner, around(owner));
            return true;
        });
    }

    private static Vec3d around(ServerPlayerEntity p) {
        double a = Effects.random(0, Math.PI * 2), d = Effects.random(2, 8);
        return Effects.ground(p.getServerWorld(), p.getPos().add(Math.cos(a) * d, 0, Math.sin(a) * d));
    }

    private static void scytheChaos(ServerPlayerEntity owner) {
        ServerWorld world = owner.getServerWorld();
        Orbit orbit = new Orbit();
        for (int i = 0; i < 4; i++) {
            orbit.scythes.add(Effects.display(world, owner.getPos().add(0, 1, 0), "devilsknife", 0.7f));
        }
        ORBITS.put(owner.getUuid(), orbit);
        Effects.repeat(t -> {
            if (t >= 800 || orbit.scythes.isEmpty() || !Effects.alive(owner) || owner.getServerWorld() != world) {
                orbit.scythes.forEach(Effects::remove);
                ORBITS.remove(owner.getUuid(), orbit);
                return false;
            }
            if (t % 10 == 0) resist(owner);
            int n = orbit.scythes.size();
            for (int i = 0; i < n; i++) {
                double a = t * 0.15 + Math.PI * 2 * i / n;
                orbit.scythes.get(i).setPosition(owner.getX() + Math.cos(a) * 1.4, owner.getY() + 1.1,
                        owner.getZ() + Math.sin(a) * 1.4);
            }
            return true;
        });
    }

    static void onHit(LivingEntity victim, DamageSource source) {
        if (Effects.dealing || source.isOf(DamageTypes.THORNS) || !(victim instanceof ServerPlayerEntity owner)) return;
        if (!(source.getAttacker() instanceof ServerPlayerEntity attacker) || attacker == owner
                || attacker.isCreative() || attacker.isSpectator()) return;
        Orbit orbit = ORBITS.get(owner.getUuid());
        int now = owner.getServerWorld().getServer().getTicks();
        if (orbit == null || orbit.scythes.isEmpty() || now < orbit.nextLaunch) return;
        orbit.nextLaunch = now + 60;
        launch(owner, attacker, orbit.scythes.remove(orbit.scythes.size() - 1));
    }

    private static void launch(ServerPlayerEntity owner, ServerPlayerEntity target, Entity scythe) {
        sound(scythe, SoundEvents.ENTITY_ARROW_SHOOT, 1f, 0.7f);
        Effects.repeat(t -> {
            Vec3d to = target.getPos().add(0, 1, 0).subtract(scythe.getPos());
            boolean lost = t > 60 || !Effects.alive(target) || target.getWorld() != scythe.getWorld();
            if (lost || to.length() <= 1) {
                if (!lost) Effects.magic(target, owner, 6);
                Effects.remove(scythe);
                return false;
            }
            Vec3d next = scythe.getPos().add(to.normalize().multiply(0.9));
            scythe.setPosition(next.x, next.y, next.z);
            return true;
        });
    }

    static void passives(MinecraftServer server) {
        if (server.getTicks() % 5 != 0) return;
        long now = System.currentTimeMillis();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            Long ready = CAROUSEL_READY.get(p.getUuid());
            if (ready != null && now >= ready) {
                CAROUSEL_READY.remove(p.getUuid());
                p.sendMessage(Text.literal("Carousel is off cooldown!").formatted(Formatting.LIGHT_PURPLE), false);
            }
            boolean holding = DevilsKnifeMod.modeOf(p.getMainHandStack()) != null
                    || DevilsKnifeMod.modeOf(p.getOffHandStack()) != null;
            if (!holding || !p.isAlive() || p.isSpectator()) continue;
            p.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 15, 1, true, false, true));
            if (p.getHealth() <= 6 && !CAROUSEL_READY.containsKey(p.getUuid())) {
                CAROUSEL_READY.put(p.getUuid(), now + 300_000);
                carousel(p);
            }
        }
    }

    private static boolean foe(Entity e, Entity owner) {
        if (e == owner || !e.isAlive()) return false;
        if (e instanceof PlayerEntity p) return !p.isCreative() && !p.isSpectator();
        return e instanceof Monster;
    }

    private static void carousel(ServerPlayerEntity owner) {
        ServerWorld world = owner.getServerWorld();
        sound(owner, SoundEvents.ENTITY_HORSE_ANGRY, 1f, 1f);
        for (int i = 0; i < 4; i++) {
            AbstractHorseEntity horse = (i % 2 == 0 ? EntityType.HORSE : EntityType.DONKEY).create(world, SpawnReason.TRIGGERED);
            double a = Math.PI / 2 * i;
            Vec3d spot = owner.getPos().add(Math.cos(a) * 2.5, 0, Math.sin(a) * 2.5);
            BlockPos pos = BlockPos.ofFloored(spot);
            if (!world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()) spot = owner.getPos();
            horse.refreshPositionAndAngles(spot.x, spot.y, spot.z, 0, 0);
            horse.setInvulnerable(true);
            EntityAttributeInstance speed = horse.getAttributeInstance(EntityAttributes.MOVEMENT_SPEED);
            if (speed != null) speed.setBaseValue(0.25);
            horse.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 700, 4));
            world.spawnEntity(horse);
            Effects.track(horse);
            int index = i;
            Effects.repeat(t -> gallop(horse, owner, index, t));
        }
    }

    private static boolean gallop(AbstractHorseEntity horse, ServerPlayerEntity owner, int index, int t) {
        if (t >= 600 || !horse.isAlive() || owner.isDisconnected()) {
            Effects.remove(horse);
            return false;
        }
        ServerWorld world = (ServerWorld) horse.getWorld();
        // no riding the carousel
        horse.removeAllPassengers();
        for (Entity e : world.getOtherEntities(horse, horse.getBoundingBox().expand(0.2), x -> foe(x, owner))) {
            if (e instanceof LivingEntity living) {
                Effects.magic(living, owner, 4);
                sound(horse, SoundEvents.ENTITY_CHICKEN_EGG, 1f, 0.6f);
                Effects.remove(horse);
                return false;
            }
        }
        if (t % 10 == 0) {
            Entity best = null;
            for (Entity e : world.getOtherEntities(horse, horse.getBoundingBox().expand(16, 6, 16), x -> foe(x, owner))) {
                if (best == null || e.squaredDistanceTo(horse) < best.squaredDistanceTo(horse)) best = e;
            }
            double a = t * 0.05 + Math.PI / 2 * index;
            Vec3d goal = best != null ? best.getPos() : owner.getPos().add(Math.cos(a) * 5, 0, Math.sin(a) * 5);
            horse.getNavigation().startMovingTo(goal.x, goal.y, goal.z, 1.3);
        }
        return true;
    }
}
