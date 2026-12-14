package dev.cubism.gas;

import dev.cubism.CubismMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.FlyingMob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.DeferredSpawnEggItem;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumSet;

/** Flying ray-like predator patrolling Gas Giant floating islands and dropping {@code cubism:sky_membrane}. */
public class SkyMantaEntity extends FlyingMob implements Enemy {
	private static final double MIN_ALTITUDE = 68.0;
	private static final double MAX_ALTITUDE = 155.0;

	private static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
		DeferredRegister.create(Registries.ENTITY_TYPE, CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS =
		DeferredRegister.createItems(CubismMod.MOD_ID);

	public static final DeferredHolder<EntityType<?>, EntityType<SkyMantaEntity>> TYPE = ENTITY_TYPES.register(
		"sky_manta",
		() -> EntityType.Builder.of(SkyMantaEntity::new, MobCategory.MONSTER)
			.sized(1.4F, 0.5F)
			.clientTrackingRange(8)
			.build("sky_manta")
	);

	public static final DeferredItem<Item> SKY_MEMBRANE = ITEMS.register(
		"sky_membrane", () -> new Item(new Item.Properties())
	);

	public static final DeferredItem<Item> SKY_MANTA_SPAWN_EGG = ITEMS.register(
		"sky_manta_spawn_egg",
		() -> new DeferredSpawnEggItem(TYPE, 0x8C4A1C, 0xF2A649, new Item.Properties())
	);

	public SkyMantaEntity(EntityType<? extends SkyMantaEntity> entityType, Level level) {
		super(entityType, level);
		this.xpReward = 8;
		this.moveControl = new MantaMoveControl(this);
	}

	public static void register(IEventBus modEventBus) {
		ENTITY_TYPES.register(modEventBus);
		ITEMS.register(modEventBus);
		modEventBus.addListener((EntityAttributeCreationEvent event) ->
			event.put(TYPE.get(), createAttributes().build())
		);
		modEventBus.addListener((RegisterSpawnPlacementsEvent event) ->
			event.register(
				TYPE.get(),
				SpawnPlacementTypes.NO_RESTRICTIONS,
				Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
				SkyMantaEntity::checkMantaSpawnRules,
				RegisterSpawnPlacementsEvent.Operation.REPLACE
			)
		);
	}

	public static AttributeSupplier.Builder createAttributes() {
		return createMobAttributes()
			.add(Attributes.MAX_HEALTH, 24.0)
			.add(Attributes.FLYING_SPEED, 0.6)
			.add(Attributes.ATTACK_DAMAGE, 5.0)
			.add(Attributes.FOLLOW_RANGE, 40.0);
	}

	public static boolean checkMantaSpawnRules(
		EntityType<SkyMantaEntity> type, ServerLevelAccessor level, MobSpawnType spawnType, BlockPos pos, RandomSource random
	) {
		return pos.getY() >= 68 && pos.getY() <= 155 && level.getBlockState(pos).isAir();
	}

	@Override
	protected void registerGoals() {
		this.goalSelector.addGoal(1, new SkyMantaCircleAndSwoopGoal(this));
		this.goalSelector.addGoal(2, new RandomFloatAroundGoal(this));
	}

	@Override
	protected SoundEvent getAmbientSound() {
		return SoundEvents.PHANTOM_AMBIENT;
	}

	@Override
	protected SoundEvent getHurtSound(DamageSource source) {
		return SoundEvents.PHANTOM_HURT;
	}

	@Override
	protected SoundEvent getDeathSound() {
		return SoundEvents.PHANTOM_DEATH;
	}

	@Override
	protected float getSoundVolume() {
		return 0.75F;
	}

	private static double clampAltitude(double y) {
		return Mth.clamp(y, MIN_ALTITUDE, MAX_ALTITUDE);
	}

	private static final class MantaMoveControl extends MoveControl {
		MantaMoveControl(SkyMantaEntity manta) {
			super(manta);
		}

		@Override
		public void tick() {
			if (this.operation != Operation.MOVE_TO) {
				return;
			}
			Vec3 diff = new Vec3(
				this.wantedX - this.mob.getX(),
				this.wantedY - this.mob.getY(),
				this.wantedZ - this.mob.getZ()
			);
			double dist = diff.length();
			if (dist < 0.5) {
				this.operation = Operation.WAIT;
				return;
			}
			double speed = this.speedModifier * this.mob.getAttributeValue(Attributes.FLYING_SPEED) * 0.45;
			Vec3 desired = diff.scale(speed / dist);
			this.mob.setDeltaMovement(this.mob.getDeltaMovement().lerp(desired, 0.18));

			Vec3 vel = this.mob.getDeltaMovement();
			if (vel.horizontalDistanceSqr() > 1.0E-4) {
				float yaw = (float) (Mth.atan2(vel.z, vel.x) * (180.0 / Math.PI)) - 90.0F;
				this.mob.setYRot(this.rotlerp(this.mob.getYRot(), yaw, 10.0F));
				this.mob.yBodyRot = this.mob.getYRot();
			}
		}
	}

	private static final class SkyMantaCircleAndSwoopGoal extends Goal {
		private final SkyMantaEntity manta;
		private LivingEntity target;
		private float orbitAngle;
		private boolean swooping;
		private int cooldownTicks = 40;

		SkyMantaCircleAndSwoopGoal(SkyMantaEntity manta) {
			this.manta = manta;
			this.setFlags(EnumSet.of(Flag.MOVE));
		}

		@Override
		public boolean canUse() {
			Player nearest = this.manta.level().getNearestPlayer(this.manta, 24.0);
			if (nearest != null && !nearest.isCreative() && !nearest.isSpectator()) {
				this.target = nearest;
				return true;
			}
			LivingEntity hurtTarget = this.manta.getLastHurtByMob();
			if (hurtTarget != null && hurtTarget.isAlive() && this.manta.distanceToSqr(hurtTarget) <= 40.0 * 40.0) {
				this.target = hurtTarget;
				return true;
			}
			return false;
		}

		@Override
		public boolean canContinueToUse() {
			return this.target != null && this.target.isAlive()
				&& !(this.target instanceof Player p && (p.isCreative() || p.isSpectator()))
				&& this.manta.distanceToSqr(this.target) <= 42.0 * 42.0;
		}

		@Override
		public void stop() {
			this.target = null;
			this.swooping = false;
		}

		@Override
		public void tick() {
			if (this.target == null) {
				return;
			}
			if (this.swooping) {
				double ty = clampAltitude(this.target.getY() + 0.8);
				this.manta.getMoveControl().setWantedPosition(this.target.getX(), ty, this.target.getZ(), 1.35);
				if (this.manta.distanceToSqr(this.target) < 3.2) {
					this.manta.doHurtTarget(this.target);
					this.swooping = false;
					this.cooldownTicks = 50 + this.manta.getRandom().nextInt(40);
				} else if (this.cooldownTicks-- <= -80) {
					this.swooping = false;
					this.cooldownTicks = 40;
				}
			} else {
				this.orbitAngle += 0.055F;
				double tx = this.target.getX() + Math.cos(this.orbitAngle) * 11.0;
				double tz = this.target.getZ() + Math.sin(this.orbitAngle) * 11.0;
				double ty = clampAltitude(this.target.getY() + 7.5);
				this.manta.getMoveControl().setWantedPosition(tx, ty, tz, 1.0);
				if (--this.cooldownTicks <= 0) {
					this.swooping = true;
					this.cooldownTicks = 0;
				}
			}
		}
	}

	private static final class RandomFloatAroundGoal extends Goal {
		private final SkyMantaEntity manta;
		private int retargetTicks;

		RandomFloatAroundGoal(SkyMantaEntity manta) {
			this.manta = manta;
			this.setFlags(EnumSet.of(Flag.MOVE));
		}

		@Override
		public boolean canUse() {
			return !this.manta.getMoveControl().hasWanted() || this.retargetTicks <= 0;
		}

		@Override
		public void start() {
			RandomSource rand = this.manta.getRandom();
			double tx = this.manta.getX() + (rand.nextDouble() * 2.0 - 1.0) * 20.0;
			double tz = this.manta.getZ() + (rand.nextDouble() * 2.0 - 1.0) * 20.0;
			double ty = clampAltitude(this.manta.getY() + (rand.nextDouble() * 2.0 - 1.0) * 12.0);
			this.manta.getMoveControl().setWantedPosition(tx, ty, tz, 0.85);
			this.retargetTicks = 40 + rand.nextInt(50);
		}

		@Override
		public void tick() {
			this.retargetTicks--;
		}
	}
}
