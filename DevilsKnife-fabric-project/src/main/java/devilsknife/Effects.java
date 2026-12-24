package devilsknife;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.network.packet.s2c.play.WorldBorderInitializeS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.border.WorldBorder;

/** The four first abilities, plus the tick scheduler and helpers. */
final class Effects {
    private static final List<IntTask> TASKS = new ArrayList<>();
    private static final Set<Entity> TEMP = new HashSet<>();
    private static final Set<ServerPlayerEntity> BORDERED = new HashSet<>();
    static boolean dealing;

    /** Runs every tick until the step returns false. */
    private static final class IntTask {
        final IntPredicate step;
        int tick;
        IntTask(IntPredicate step) { this.step = step; }
    }

    static void repeat(IntPredicate step) { TASKS.add(new IntTask(step)); }

    static void tick() {
        // copy: a step may schedule more tasks
        for (IntTask t : new ArrayList<>(TASKS)) {
            if (!t.step.test(t.tick++)) TASKS.remove(t);
        }
    }

    static void clear(MinecraftServer server) {
        TASKS.clear();
        TEMP.forEach(Entity::discard);
        TEMP.clear();
        BORDERED.clear();
    }

    static void track(Entity e) { TEMP.add(e); }

    static void remove(Entity e) {
        e.discard();
        TEMP.remove(e);
    }

    static double random(double a, double b) { return ThreadLocalRandom.current().nextDouble(a, b); }

    static boolean alive(ServerPlayerEntity p) { return p.isAlive() && !p.isDisconnected(); }

    static Entity display(ServerWorld world, Vec3d at, String model, float scale) {
        DisplayEntity.ItemDisplayEntity e = EntityType.ITEM_DISPLAY.create(world, SpawnReason.TRIGGERED);
        try {
            e.readNbt(StringNbtReader.parse("{item:{id:\"minecraft:paper\",count:1,components:{\"minecraft:item_model\":\"devilsknife:"
                    + model + "\"}},billboard:\"center\",brightness:{sky:15,block:15},teleport_duration:1,"
                    + "transformation:{translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],scale:[" + scale + "f," + scale + "f,"
                    + scale + "f],right_rotation:[0f,0f,0f,1f]}}"));
        } catch (CommandSyntaxException ex) {
            throw new IllegalStateException(ex);
        }
        e.setPosition(at.x, at.y, at.z);
        world.spawnEntity(e);
        track(e);
        return e;
    }

    static List<LivingEntity> targets(ServerWorld world, Vec3d at, double r, Entity owner) {
        return world.getEntitiesByClass(LivingEntity.class, Box.of(at, r * 2, r * 2, r * 2), e -> e != owner
                && e.isAlive() && !(e instanceof ArmorStandEntity)
                && !(e instanceof PlayerEntity p && (p.isCreative() || p.isSpectator())));
    }

    static void hurt(LivingEntity target, DamageSource source, float amount) {
        target.timeUntilRegen = 0;
        dealing = true;
        try {
            target.damage((ServerWorld) target.getWorld(), source, amount);
        } finally {
            dealing = false;
        }
    }

    static void magic(LivingEntity target, ServerPlayerEntity owner, float amount) {
        hurt(target, target.getWorld().getDamageSources().indirectMagic(owner, owner), amount);
    }

    static Vec3d ground(ServerWorld world, Vec3d at) {
        double y = at.y + 6;
        for (int i = 0; i < 16; i++) {
            BlockPos below = BlockPos.ofFloored(at.x, y - 1, at.z);
            if (!world.getBlockState(below).getCollisionShape(world, below).isEmpty()) break;
            y--;
        }
        return new Vec3d(at.x, Math.floor(y), at.z);
    }

    private static void fall(ServerWorld world, Vec3d target, String model, float scale, double speed,
                             Consumer<Vec3d> during, Runnable land) {
        Entity e = display(world, target.add(0, 14, 0), model, scale);
        repeat(t -> {
            double y = Math.max(target.y, e.getY() - speed);
            e.setPosition(target.x, y, target.z);
            if (during != null) during.accept(e.getPos());
            if (y > target.y) return true;
            remove(e);
            land.run();
            return false;
        });
    }

    private static void shoot(ServerWorld world, ServerPlayerEntity owner, Vec3d from, Vec3d dir, String model,
                              float scale, double speed, double range, Consumer<LivingEntity> hit) {
        Entity e = display(world, from, model, scale);
        Vec3d step = dir.normalize().multiply(speed * 0.25);
        repeat(t -> {
            Vec3d at = e.getPos();
            for (int i = 0; i < 4; i++) {
                at = at.add(step);
                List<LivingEntity> found = targets(world, at, 0.4, owner);
                BlockPos pos = BlockPos.ofFloored(at);
                if (!found.isEmpty() || !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()) {
                    if (!found.isEmpty()) hit.accept(found.get(0));
                    remove(e);
                    return false;
                }
            }
            e.setPosition(at.x, at.y, at.z);
            if (t * speed < range) return true;
            remove(e);
            return false;
        });
    }

    private static void boom(ServerWorld world, Vec3d at) {
        world.spawnParticles(ParticleTypes.EXPLOSION, at.x, at.y + 0.5, at.z, 3, 0.6, 0.3, 0.6, 0);
        world.playSound(null, at.x, at.y, at.z, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), SoundCategory.PLAYERS, 0.8f, 1.2f);
    }

    static void heartBomb(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        fall(world, target, "heart", 1.8f, 0.6, null, () -> {
            boom(world, target);
            for (LivingEntity e : targets(world, target, 2.5, owner)) {
                hurt(e, world.getDamageSources().explosion(owner, owner), 5);
            }
        });
    }

    static void heartBombs(ServerPlayerEntity owner) {
        ServerWorld world = owner.getServerWorld();
        Vec3d center = owner.getPos();
        repeat(t -> {
            if (t % 5 == 0) {
                for (int i = 0; i < 64; i++) {
                    double a = Math.PI * 2 * i / 64;
                    world.spawnParticles(ParticleTypes.WHITE_SMOKE, center.x + Math.cos(a) * 10, center.y + 0.2,
                            center.z + Math.sin(a) * 10, 2, 0.1, 0.1, 0.1, 0);
                }
            }
            if (t % 10 == 0) {
                double a = random(0, Math.PI * 2), d = 10 * Math.sqrt(random(0, 1));
                heartBomb(world, owner, ground(world, center.add(Math.cos(a) * d, 0, Math.sin(a) * d)));
            }
            return t < 700 && alive(owner) && owner.getServerWorld() == world;
        });
    }

    static void clubBomb(ServerWorld world, ServerPlayerEntity owner, Vec3d target) {
        fall(world, target, "club", 3.5f, 0.8, null, () -> {
            boom(world, target);
            for (LivingEntity e : targets(world, target, 3, owner)) magic(e, owner, 6);
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * 2 * i / 12;
                shoot(world, owner, target.add(0, 1, 0), new Vec3d(Math.cos(a), 0, Math.sin(a)), "club", 0.7f, 0.6, 12, e -> {
                    magic(e, owner, 1);
                    e.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 100, 0));
                });
            }
        });
    }

    static boolean clubAttack(ServerPlayerEntity owner) {
        HitResult hit = owner.raycast(40, 1f, false);
        if (hit.getType() != HitResult.Type.BLOCK) return false;
        BlockPos pos = ((BlockHitResult) hit).getBlockPos();
        clubBomb(owner.getServerWorld(), owner, new Vec3d(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5));
        return true;
    }

    static void spades(ServerPlayerEntity owner) {
        ServerWorld world = owner.getServerWorld();
        Vec3d from = owner.getEyePos().subtract(0, 0.2, 0);
        Vec3d look = owner.getRotationVector();
        world.playSound(null, from.x, from.y, from.z, SoundEvents.ENTITY_ARROW_SHOOT, SoundCategory.PLAYERS, 1f, 1.3f);
        for (int i = -2; i <= 2; i++) {
            shoot(world, owner, from, look.rotateY((float) Math.toRadians(i * 10)), "spade", 0.9f, 1.1, 30,
                    e -> magic(e, owner, 3));
        }
    }

    static void diamondKnives(ServerPlayerEntity owner) {
        ServerWorld world = owner.getServerWorld();
        Vec3d c = owner.getPos();
        double half = 10, in = half - 0.5;
        WorldBorder border = new WorldBorder();
        border.setCenter(c.x, c.z);
        border.setSize(half * 2);
        border.setWarningBlocks(0);
        Set<LivingEntity> inside = new HashSet<>();
        repeat(t -> {
            if (t >= 600 || !alive(owner) || owner.getServerWorld() != world) {
                for (LivingEntity e : inside) {
                    if (e instanceof ServerPlayerEntity p && BORDERED.remove(p) && !p.isDisconnected()) {
                        p.networkHandler.sendPacket(new WorldBorderInitializeS2CPacket(p.getServerWorld().getWorldBorder()));
                    }
                }
                return false;
            }
            Box area = new Box(c.x - half, c.y - 64, c.z - half, c.x + half, c.y + 64, c.z + half);
            for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class, area,
                    x -> !(x instanceof ArmorStandEntity) && !(x instanceof PlayerEntity p && (p.isCreative() || p.isSpectator())))) {
                if (inside.add(e) && e instanceof ServerPlayerEntity p && BORDERED.add(p)) {
                    p.networkHandler.sendPacket(new WorldBorderInitializeS2CPacket(border));
                }
            }
            for (LivingEntity e : inside) {
                if (!e.isAlive() || e.getWorld() != world) continue;
                double x = Math.clamp(e.getX(), c.x - in, c.x + in), z = Math.clamp(e.getZ(), c.z - in, c.z + in);
                if (x != e.getX() || z != e.getZ()) e.requestTeleport(x, e.getY(), z);
            }
            if (t % 10 == 0) {
                Vec3d spot = ground(world, c.add(random(-in, in), 0, random(-in, in)));
                Set<LivingEntity> done = new HashSet<>();
                fall(world, spot, "diamond", 1.2f, 0.7, at -> {
                    for (LivingEntity e : targets(world, at, 1.2, owner)) {
                        if (!inside.contains(e) || !done.add(e)) continue;
                        magic(e, owner, 2);
                        e.addStatusEffect(new StatusEffectInstance(StatusEffects.WITHER, 100, 0));
                    }
                }, () -> {});
            }
            return true;
        });
    }
}
