package net.swofty.type.skyblockgeneric.region;

import lombok.SneakyThrows;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import net.swofty.commons.ServerType;
import net.swofty.type.generic.HypixelConst;
import net.swofty.type.generic.HypixelTypeLoader;
import net.swofty.type.skyblockgeneric.data.regions.RegionCatalog;
import net.swofty.type.skyblockgeneric.entity.mob.ai.ClosestEntityRegionTarget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class SkyBlockRegionTest {
    private static Map<String, SkyBlockRegion> cache;
    private static Field snapshotField;
    private static Method updateSnapshot;
    private Map<String, SkyBlockRegion> originalRegions;
    private Object originalSnapshot;
    private HypixelTypeLoader originalLoader;
    private final List<Entity> entities = new ArrayList<>();
    private final List<Instance> instances = new ArrayList<>();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void initialize() throws ReflectiveOperationException {
        MinecraftServer.init();
        Field cacheField = SkyBlockRegion.class.getDeclaredField("REGION_CACHE");
        cacheField.setAccessible(true);
        cache = (Map<String, SkyBlockRegion>) cacheField.get(null);
        snapshotField = SkyBlockRegion.class.getDeclaredField("regionSnapshot");
        snapshotField.setAccessible(true);
        updateSnapshot = SkyBlockRegion.class.getDeclaredMethod("updateRegionSnapshot");
        updateSnapshot.setAccessible(true);
    }

    @BeforeEach
    void isolateRegistry() throws ReflectiveOperationException {
        originalRegions = new HashMap<>(cache);
        originalSnapshot = snapshotField.get(null);
        originalLoader = HypixelConst.getTypeLoader();
        cache.clear();
        updateSnapshot.invoke(null);
    }

    @AfterEach
    void cleanup() throws ReflectiveOperationException {
        entities.forEach(Entity::remove);
        instances.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
        cache.clear();
        cache.putAll(originalRegions);
        snapshotField.set(null, originalSnapshot);
        HypixelConst.setTypeLoader(originalLoader);
    }

    @Test
    void normalizesReversedFractionalCornersUsingBlockCoordinates() {
        SkyBlockRegion region = region("fractional", new Pos(3.9, 2.1, -0.1), new Pos(-2.1, -1.9, -3.1));

        assertEquals(List.of(-3, 3, -2, 2, -4, -1), region.getBounds());
        assertEquals(140, region.getVolume());
        assertTrue(region.insideRegion(new Pos(-3, -2, -4)));
        assertTrue(region.insideRegion(new Pos(3, 2, -1)));
        assertFalse(region.insideRegion(new Pos(3.01, 0, -2)));
    }

    @Test
    void includesAllFacesAndExcludesPointsImmediatelyOutsideThem() {
        SkyBlockRegion region = region("faces", new Pos(-5, -6, -7), new Pos(10, 11, 12));
        for (Pos point : List.of(new Pos(-5, 0, 0), new Pos(10, 0, 0),
                new Pos(0, -6, 0), new Pos(0, 11, 0), new Pos(0, 0, -7), new Pos(0, 0, 12))) {
            assertTrue(region.insideRegion(point), point.toString());
        }
        for (Pos point : List.of(new Pos(Math.nextDown(-5D), 0, 0), new Pos(Math.nextUp(10D), 0, 0),
                new Pos(0, Math.nextDown(-6D), 0), new Pos(0, Math.nextUp(11D), 0),
                new Pos(0, 0, Math.nextDown(-7D)), new Pos(0, 0, Math.nextUp(12D)))) {
            assertFalse(region.insideRegion(point), point.toString());
        }
    }

    @Test
    void aSingleBlockCoordinateHasUnitVolumeAndTheExistingExactBoundary() {
        Pos point = new Pos(-2, 3, 4);
        SkyBlockRegion region = region("single", point, point);

        assertEquals(1, region.getVolume());
        assertTrue(region.insideRegion(point));
        assertFalse(region.insideRegion(point.add(0.01, 0, 0)));
        assertEquals(point, region.getRandomPosition());
    }

    @Test
    void boundsListsRemainIndependentAndDoNotExposeTheNumericCache() {
        SkyBlockRegion region = region("copy", Pos.ZERO, new Pos(5, 6, 7));
        List<Integer> bounds = region.getBounds();
        bounds.set(0, -100);

        assertFalse(region.insideRegion(new Pos(-1, 0, 0)));
        assertEquals(List.of(0, 5, 0, 6, 0, 7), region.getBounds());
        region.setSecondLocation(new Pos(8, 9, 10));
        assertEquals(5, bounds.get(1));
        assertEquals(List.of(0, 8, 0, 9, 0, 10), region.getBounds());
        assertThrows(UnsupportedOperationException.class, () -> bounds.add(11));
    }

    @Test
    void changingEitherCornerRefreshesContainmentAndInvalidatesVolume() {
        SkyBlockRegion region = region("edit", Pos.ZERO, new Pos(9, 9, 9));
        assertEquals(1000, region.getVolume());

        region.setFirstLocation(new Pos(8, 8, 8));
        assertEquals(-1, region.getCachedVolume());
        assertEquals(8, region.getVolume());
        assertFalse(region.insideRegion(Pos.ZERO));
        assertTrue(region.insideRegion(new Pos(9, 9, 9)));

        region.setSecondLocation(new Pos(-2, -2, -2));
        assertEquals(-1, region.getCachedVolume());
        assertEquals(1331, region.getVolume());
        assertEquals(List.of(-2, 8, -2, 8, -2, 8), region.getBounds());
        assertTrue(region.insideRegion(Pos.ZERO));
        assertFalse(region.insideRegion(new Pos(9, 9, 9)));
    }

    @Test
    void computesLargeVolumesWithLongArithmetic() {
        SkyBlockRegion region = region("large", Pos.ZERO, new Pos(100_000, 100_000, 100_000));

        assertEquals(1_000_030_000_300_001L, region.getVolume());
        assertEquals(1_000_030_000_300_001L, region.getVolume());
    }

    @Test
    void preservesIncompleteCornerConstructionAndRecovery() {
        SkyBlockRegion region = region("incomplete", null, null);
        region.setFirstLocation(Pos.ZERO);
        assertThrows(NullPointerException.class, region::getBounds);

        region.setSecondLocation(new Pos(2, 2, 2));
        assertEquals(27, region.getVolume());
        assertTrue(region.insideRegion(Pos.ZERO));
        region.setFirstLocation(null);
        assertThrows(NullPointerException.class, () -> region.insideRegion(Pos.ZERO));
        region.setFirstLocation(new Pos(1, 1, 1));
        assertEquals(8, region.getVolume());
    }

    @Test
    void randomPositionsKeepTheExistingExclusiveMaximumAndFixedAxes() {
        SkyBlockRegion region = region("random", new Pos(-3, 2, -4), new Pos(4, 2, 5));
        for (int i = 0; i < 100; i++) {
            Pos point = region.getRandomPosition();
            assertTrue(point.x() >= -3 && point.x() < 4);
            assertEquals(2, point.y());
            assertTrue(point.z() >= -4 && point.z() < 5);
            assertEquals(point.blockX(), point.x());
            assertEquals(point.blockZ(), point.z());
        }
        region.setSecondLocation(new Pos(-3, 2, -4));
        assertEquals(new Pos(-3, 2, -4), region.getRandomPosition());
    }

    @Test
    void selectsTheSmallestOverlappingRegionAndReturnsNullOutside() {
        SkyBlockRegion outer = region("outer", new Pos(-10, -10, -10), new Pos(10, 10, 10));
        SkyBlockRegion inner = region("inner", new Pos(-1, -1, -1), new Pos(1, 1, 1));
        register(outer, inner);

        assertSame(inner, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
        assertSame(outer, SkyBlockRegion.getRegionOfPosition(new Pos(5, 5, 5)));
        assertNull(SkyBlockRegion.getRegionOfPosition(new Pos(11, 0, 0)));
    }

    @Test
    void equalVolumesKeepTheRegistryIterationTieOrder() {
        SkyBlockRegion first = region("first", new Pos(-1, -1, -1), new Pos(1, 1, 1));
        SkyBlockRegion second = region("second", new Pos(-1, -1, -1), new Pos(1, 1, 1));
        register(first, second);
        SkyBlockRegion expected = SkyBlockRegion.getRegions().getFirst();

        assertSame(expected, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
    }

    @Test
    void coordinateEditsImmediatelyChangeOverlapSelection() {
        SkyBlockRegion edited = region("edited", Pos.ZERO, new Pos(2, 2, 2));
        SkyBlockRegion other = region("other", Pos.ZERO, new Pos(4, 4, 4));
        register(edited, other);
        assertSame(edited, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));

        edited.setSecondLocation(new Pos(10, 10, 10));
        assertSame(other, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
        edited.setFirstLocation(new Pos(9, 9, 9));
        assertSame(edited, SkyBlockRegion.getRegionOfPosition(new Pos(9, 9, 9)));
        assertSame(other, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
    }

    @Test
    void publicRegionListsAreDetachedFromTheLookupRegistry() {
        SkyBlockRegion original = region("registered", Pos.ZERO, new Pos(1, 1, 1));
        register(original);
        List<SkyBlockRegion> list = SkyBlockRegion.getRegions();
        list.clear();
        list.add(region("not-registered", Pos.ZERO, Pos.ZERO));

        assertSame(original, SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
        assertSame(original, SkyBlockRegion.getFromID("REGISTERED"));
        assertEquals(List.of(original), SkyBlockRegion.getRegions());
    }

    @Test
    void pointAndEntityLookupsPreserveFractionalPositions() {
        SkyBlockRegion region = region("point", Pos.ZERO, new Pos(5, 5, 5));
        register(region);
        Point point = new Vec(5, 0.5, 0.5);
        assertSame(region, SkyBlockRegion.getRegionOfPosition(point));
        assertNull(SkyBlockRegion.getRegionOfPosition((Point) new Vec(5.01, 0.5, 0.5)));
        Entity entity = mob(instance(), new Pos(0.5, 0.5, 0.5));
        assertSame(region, SkyBlockRegion.getRegionOfEntity(entity));
        assertTrue(region.insideRegion(entity));
        entity.refreshPosition(new Pos(6, 0, 0));
        assertNull(SkyBlockRegion.getRegionOfEntity(entity));
    }

    @Test
    void typeChangesAreVisibleWithoutRecachingTheRegion() {
        SkyBlockRegion region = region("type", Pos.ZERO, new Pos(1, 1, 1));
        register(region);
        assertSame(region, SkyBlockRegion.getRandomRegionOfType(RegionType.VILLAGE));

        region.setType(RegionType.BANK);
        assertNull(SkyBlockRegion.getRandomRegionOfType(RegionType.VILLAGE));
        assertSame(region, SkyBlockRegion.getRandomRegionOfType(RegionType.BANK));
    }

    @Test
    void bulkReloadRefreshesTheSnapshotAndPreservesServerFilteringAndDefaults() {
        SkyBlockRegion stale = region("stale", new Pos(50_000, 0, 0), new Pos(50_001, 1, 1));
        register(stale);
        useServerType(ServerType.SKYBLOCK_HUB);

        SkyBlockRegion.cacheRegions();

        assertNull(SkyBlockRegion.getFromID("stale"));
        assertNull(SkyBlockRegion.getRegionOfPosition(stale.getFirstLocation()));
        assertNotNull(SkyBlockRegion.getIslandRegion());
        assertNotNull(SkyBlockRegion.getGardenRegion());
        long expected = RegionCatalog.getAllRegions().stream()
                .filter(region -> region.getType() != null && region.getType() != RegionType.PRIVATE_ISLAND
                        && region.getType() != RegionType.THE_GARDEN && region.getServerType() == ServerType.SKYBLOCK_HUB)
                .count();
        assertEquals(expected + 2, SkyBlockRegion.getRegions().size());
        SkyBlockRegion sample = SkyBlockRegion.getRegions().stream()
                .filter(region -> region.getType() == RegionType.VILLAGE).findFirst().orElseThrow();
        assertSame(referenceLookup(sample.getFirstLocation()), SkyBlockRegion.getRegionOfPosition(sample.getFirstLocation()));

        useServerType(ServerType.SKYBLOCK_DEEP_CAVERNS);
        SkyBlockRegion.cacheRegions();
        assertTrue(SkyBlockRegion.getRegions().stream().allMatch(region -> region.getType() == RegionType.PRIVATE_ISLAND
                || region.getType() == RegionType.THE_GARDEN || region.getServerType() == ServerType.SKYBLOCK_DEEP_CAVERNS));
    }

    @Test
    void replacingARegisteredRegionDoesNotLeaveTheOldObjectInLookups() {
        SkyBlockRegion original = region("replace", Pos.ZERO, new Pos(2, 2, 2));
        register(original);
        SkyBlockRegion replacement = region("replace", new Pos(10, 10, 10), new Pos(12, 12, 12));

        register(replacement);

        assertNull(SkyBlockRegion.getRegionOfPosition(Pos.ZERO));
        assertSame(replacement, SkyBlockRegion.getRegionOfPosition(new Pos(11, 11, 11)));
        assertEquals(List.of(replacement), SkyBlockRegion.getRegions());
    }

    @Test
    void lookupMatchesTheOriginalRulesAcrossManyRegionsAndEdits() {
        Random random = new Random(42);
        for (int i = 0; i < 60; i++) {
            Pos first = new Pos(random.nextDouble(-20, 20), random.nextDouble(-20, 20), random.nextDouble(-20, 20));
            Pos second = new Pos(random.nextDouble(-20, 20), random.nextDouble(-20, 20), random.nextDouble(-20, 20));
            register(region("region-" + i, first, second));
        }
        for (int i = 0; i < 500; i++) {
            Pos point = new Pos(random.nextDouble(-25, 25), random.nextDouble(-25, 25), random.nextDouble(-25, 25));
            assertSame(referenceLookup(point), SkyBlockRegion.getRegionOfPosition(point), point.toString());
        }
        for (SkyBlockRegion region : SkyBlockRegion.getRegions()) {
            region.setSecondLocation(region.getFirstLocation());
            assertEquals(1, region.getVolume());
            Pos point = new Pos(region.getFirstLocation().blockX(), region.getFirstLocation().blockY(), region.getFirstLocation().blockZ());
            assertSame(referenceLookup(point), SkyBlockRegion.getRegionOfPosition(point));
        }
    }

    @Test
    void regionTargetingChoosesTheNearestCandidateInTheAllowedSmallestRegion() {
        Instance instance = instance();
        EntityCreature source = mob(instance, Pos.ZERO);
        EntityCreature denied = mob(instance, new Pos(2, 0, 0));
        EntityCreature allowed = mob(instance, new Pos(5, 0, 0));
        mob(instance, new Pos(7, 0, 0));
        SkyBlockRegion outer = region("outer", new Pos(-10, -1, -1), new Pos(10, 1, 1));
        SkyBlockRegion inner = region("inner", new Pos(1, -1, -1), new Pos(3, 1, 1));
        inner.setType(RegionType.BANK);
        register(outer, inner);
        ClosestEntityRegionTarget selector = new ClosestEntityRegionTarget(source, 16, entity -> true, RegionType.VILLAGE);

        assertSame(allowed, selector.findTarget());
        inner.setFirstLocation(new Pos(20, -1, -1));
        inner.setSecondLocation(new Pos(30, 1, 1));
        assertSame(denied, selector.findTarget());
    }

    @Test
    void regionTargetingStillAcceptsCandidatesOutsideAllRegions() {
        Instance instance = instance();
        EntityCreature source = mob(instance, Pos.ZERO);
        EntityCreature outside = mob(instance, new Pos(-2, 0, 0));
        register(region("positive", new Pos(1, -1, -1), new Pos(10, 1, 1)));

        assertSame(outside, new ClosestEntityRegionTarget(source, 10, entity -> true, RegionType.BANK).findTarget());
    }

    @Test
    void regionTargetingPreservesPredicateRangeRemovalAndMissingInstanceGuards() {
        EntityCreature unspawned = mob(null, Pos.ZERO);
        assertNull(new ClosestEntityRegionTarget(unspawned, 10, entity -> true, RegionType.VILLAGE).findTarget());
        Instance instance = instance();
        EntityCreature source = mob(instance, Pos.ZERO);
        EntityCreature rejected = mob(instance, new Pos(1, 0, 0));
        EntityCreature removed = mob(instance, new Pos(2, 0, 0));
        removed.remove();
        EntityCreature allowed = mob(instance, new Pos(3, 0, 0));
        EntityCreature distant = mob(instance, new Pos(20, 0, 0));

        assertSame(allowed, new ClosestEntityRegionTarget(source, 10, entity -> entity != rejected, RegionType.VILLAGE).findTarget());
        assertNull(new ClosestEntityRegionTarget(source, 10, entity -> entity == distant, RegionType.VILLAGE).findTarget());
    }

    private static SkyBlockRegion region(String name, Pos first, Pos second) {
        return new SkyBlockRegion(name, first, second, RegionType.VILLAGE, ServerType.SKYBLOCK_HUB);
    }

    @SneakyThrows
    private static void register(SkyBlockRegion... regions) {
        for (SkyBlockRegion region : regions) cache.put(region.getName(), region);
        updateSnapshot.invoke(null);
    }

    private static void useServerType(ServerType type) {
        HypixelConst.setTypeLoader((HypixelTypeLoader) Proxy.newProxyInstance(HypixelTypeLoader.class.getClassLoader(),
                new Class<?>[]{HypixelTypeLoader.class}, (_, method, _) -> {
                    if (method.getName().equals("getType")) return type;
                    throw new UnsupportedOperationException(method.getName());
                }));
    }

    private Instance instance() {
        Instance instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instances.add(instance);
        return instance;
    }

    private EntityCreature mob(Instance instance, Pos position) {
        EntityCreature mob = new EntityCreature(EntityType.ZOMBIE);
        entities.add(mob);
        mob.setNoGravity(true);
        if (instance != null) mob.setInstance(instance, position).join();
        return mob;
    }

    private static SkyBlockRegion referenceLookup(Pos point) {
        SkyBlockRegion smallest = null;
        long smallestVolume = Long.MAX_VALUE;
        for (SkyBlockRegion region : SkyBlockRegion.getRegions()) {
            Pos first = region.getFirstLocation(), second = region.getSecondLocation();
            int minX = Math.min(first.blockX(), second.blockX()), maxX = Math.max(first.blockX(), second.blockX());
            int minY = Math.min(first.blockY(), second.blockY()), maxY = Math.max(first.blockY(), second.blockY());
            int minZ = Math.min(first.blockZ(), second.blockZ()), maxZ = Math.max(first.blockZ(), second.blockZ());
            if (point.x() < minX || point.x() > maxX || point.y() < minY || point.y() > maxY || point.z() < minZ || point.z() > maxZ) continue;
            long volume = ((long) maxX - minX + 1) * ((long) maxY - minY + 1) * ((long) maxZ - minZ + 1);
            if (volume < smallestVolume) {
                smallestVolume = volume;
                smallest = region;
            }
        }
        return smallest;
    }
}
