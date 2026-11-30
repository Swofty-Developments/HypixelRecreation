package net.swofty.type.skyblockgeneric.region;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.swofty.commons.ServerType;
import net.swofty.type.generic.HypixelConst;
import net.swofty.type.skyblockgeneric.data.regions.RegionCatalog;
import net.swofty.type.skyblockgeneric.entity.mob.SkyBlockMob;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

@Getter
@Setter
public class SkyBlockRegion {
    private static final Map<String, SkyBlockRegion> REGION_CACHE = new HashMap<>();
    private static volatile SkyBlockRegion[] regionSnapshot = new SkyBlockRegion[0];

    private final String name;
    private Pos firstLocation;
    private Pos secondLocation;
    private RegionType type;
    private ServerType serverType;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private volatile int[] cachedBounds;

    public SkyBlockRegion(String name, Pos firstLocation, Pos secondLocation, RegionType type, ServerType serverType) {
        this.name = name.toLowerCase();
        this.firstLocation = firstLocation;
        this.secondLocation = secondLocation;
        this.type = type;
        this.serverType = serverType;
        updateBounds();
    }

    public synchronized void setFirstLocation(Pos firstLocation) {
        this.firstLocation = firstLocation;
        updateBounds();
    }

    public synchronized void setSecondLocation(Pos secondLocation) {
        this.secondLocation = secondLocation;
        updateBounds();
    }

    private void updateBounds() {
        cachedBounds = firstLocation == null || secondLocation == null ? null : new int[]{
                Math.min(firstLocation.blockX(), secondLocation.blockX()),
                Math.max(firstLocation.blockX(), secondLocation.blockX()),
                Math.min(firstLocation.blockY(), secondLocation.blockY()),
                Math.max(firstLocation.blockY(), secondLocation.blockY()),
                Math.min(firstLocation.blockZ(), secondLocation.blockZ()),
                Math.max(firstLocation.blockZ(), secondLocation.blockZ())
        };
        cachedVolume = -1;
    }

    public void save() {
        RegionCatalog.save(this);
        REGION_CACHE.put(name, this);
        updateRegionSnapshot();
    }

    public Pos getRandomPosition() {
        int[] bounds = cachedBounds;

        int xMin = bounds[0], xMax = bounds[1];
        int yMin = bounds[2], yMax = bounds[3];
        int zMin = bounds[4], zMax = bounds[5];

        Random random = new Random();

        int x = xMax > xMin ? random.nextInt(xMax - xMin) + xMin : xMin;
        int y = yMax > yMin ? random.nextInt(yMax - yMin) + yMin : yMin;
        int z = zMax > zMin ? random.nextInt(zMax - zMin) + zMin : zMin;

        return new Pos(x, y, z);
    }

    /**
     * Gets a random position for an entity to spawn in the region
     *
     * @param instance The instance to check if the position is valid in
     * @return A random position in the region, or null if there is no valid position
     * @see SkyBlockMob#spawn()
     * @see SkyBlockMob#setInstance(Instance, Pos)
     */
    public @Nullable Pos getRandomPositionForEntity(Instance instance) {
        // Checks if there is a 2 block gap up the Y level and if the block below is solid

        int tries = 0;
        while (true) {
            tries++;
            Pos randomPosition = getRandomPosition();
            Pos blockAbove = randomPosition.add(0, 1, 0);
            Pos blockBelow = randomPosition.sub(0, 1, 0);

            if (tries > 5) {
                return null;
            }

            if (instance.isChunkLoaded(randomPosition)
                && instance.getBlock(randomPosition).air()
                && instance.getBlock(blockAbove).air()
                && !instance.getBlock(blockBelow).air())
                return randomPosition;
        }
    }

    public void delete() {
        REGION_CACHE.remove(name);
        updateRegionSnapshot();
        RegionCatalog.delete(name);
    }

    public static List<SkyBlockRegion> getRegions() {
        return new ArrayList<>(REGION_CACHE.values());
    }

    public static SkyBlockRegion getFromID(String id) {
        if (REGION_CACHE.containsKey(id.toLowerCase()))
            return REGION_CACHE.get(id.toLowerCase());
        return null;
    }

    public static SkyBlockRegion getRegionOfEntity(Entity entity) {
        return getRegionOfPosition(entity.getPosition());
    }

    public static List<SkyBlockMob> getMobsInRegion(RegionType region) {
        List<SkyBlockMob> mobs = new ArrayList<>();
        for (SkyBlockMob mob : SkyBlockMob.getMobs()) {
            SkyBlockRegion regionOfEntity = getRegionOfEntity(mob);

            if (regionOfEntity != null && regionOfEntity.getType() == region)
                mobs.add(mob);
        }
        return mobs;
    }

    public static SkyBlockRegion getRegionOfPosition(Point point) {
        return getRegionOfPosition(point.asPos());
    }

    public static SkyBlockRegion getRandomRegionOfType(RegionType type) {
        List<SkyBlockRegion> regions = new ArrayList<>();
        for (SkyBlockRegion region : regionSnapshot) {
            if (region.getType() == type)
                regions.add(region);
        }
        if (regions.isEmpty()) return null;
        double random = Math.random();
        int index = (int) (random * regions.size());
        return regions.get(index);
    }

    private volatile long cachedVolume = -1;

    public long getVolume() {
        long volume = cachedVolume;
        if (volume != -1) return volume;

        synchronized (this) {
            if (cachedVolume == -1) {
                int[] bounds = cachedBounds;
                long x = (long) bounds[1] - bounds[0] + 1;
                long y = (long) bounds[3] - bounds[2] + 1;
                long z = (long) bounds[5] - bounds[4] + 1;
                cachedVolume = x * y * z;
            }
            return cachedVolume;
        }
    }

    public static SkyBlockRegion getRegionOfPosition(Pos position) {
        SkyBlockRegion smallest = null;
        long smallestVolume = Long.MAX_VALUE;

        for (SkyBlockRegion region : regionSnapshot) {
            if (!region.insideRegion(position))
                continue;

            long volume = region.getVolume();
            if (volume < smallestVolume) {
                smallestVolume = volume;
                smallest = region;
            }
        }

        return smallest;
    }

    public boolean insideRegion(Entity entity) {
        return insideRegion(entity.getPosition());
    }

    public boolean insideRegion(Pos location) {
        int[] bounds = cachedBounds;
        double x = location.x(), y = location.y(), z = location.z();
        return x >= bounds[0] && x <= bounds[1] &&
            y >= bounds[2] && y <= bounds[3] &&
            z >= bounds[4] && z <= bounds[5];
    }

    public List<Integer> getBounds() {
        int[] bounds = cachedBounds;
        return Arrays.asList(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
    }

    private static void updateRegionSnapshot() {
        regionSnapshot = REGION_CACHE.values().toArray(SkyBlockRegion[]::new);
    }

    public static void cacheRegions() {
        REGION_CACHE.clear();
        for (SkyBlockRegion region : RegionCatalog.getAllRegions()) {
            if (region.getType() == null || region.getType() == RegionType.PRIVATE_ISLAND || region.getType() == RegionType.THE_GARDEN) {
                continue;
            }
            ServerType typeOfRegion = region.getServerType();
            if (typeOfRegion != HypixelConst.getTypeLoader().getType())
                continue;

            REGION_CACHE.put(region.getName(), region);
        }
        REGION_CACHE.put("island", new SkyBlockRegion("island",
            new Pos(0, 0, 0),
            new Pos(0, 0, 0),
            RegionType.PRIVATE_ISLAND,
            ServerType.SKYBLOCK_ISLAND));
        REGION_CACHE.put("the_garden", new SkyBlockRegion("the_garden",
            new Pos(0, 0, 0),
            new Pos(0, 0, 0),
            RegionType.THE_GARDEN,
            ServerType.SKYBLOCK_GARDEN));
        updateRegionSnapshot();
    }

    public static SkyBlockRegion getIslandRegion() {
        return REGION_CACHE.get("island");
    }

    public static SkyBlockRegion getGardenRegion() {
        return REGION_CACHE.get("the_garden");
    }
}
