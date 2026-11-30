package net.swofty.type.generic.tab;

import net.kyori.adventure.text.Component;
import net.minestom.server.color.TeamColor;
import net.minestom.server.entity.GameMode;
import net.minestom.server.network.packet.server.play.PlayerInfoRemovePacket;
import net.minestom.server.network.packet.server.play.PlayerInfoUpdatePacket;
import net.minestom.server.network.packet.server.play.TeamsPacket;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Scheduler;
import net.minestom.server.timer.TaskSchedule;
import net.swofty.type.generic.HypixelGenericLoader;
import net.swofty.type.generic.text.HypixelTextRenderer;
import net.swofty.type.generic.text.RenderContext;
import net.swofty.type.generic.user.HypixelPlayer;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public abstract class TablistManager {
    private static final Map<HypixelPlayer, PlayerTabCache> tablistEntries = new ConcurrentHashMap<>();

    private static final class PlayerTabCache {
        private final Map<Integer, PlayerInfoUpdatePacket.Entry> tabEntries = new LinkedHashMap<>();
        private final Set<String> createdTeams = new HashSet<>();
        private Locale locale;
    }

    public abstract List<TablistModule> getModules();

    public void deleteTablistEntries(HypixelPlayer player) {
        tablistEntries.remove(player);
    }

    public void nullifyCache(HypixelPlayer player) {
        PlayerTabCache cache = tablistEntries.get(player);
        if (cache == null) return;

        synchronized (cache) {
            if (!cache.tabEntries.isEmpty()) {
                List<UUID> uuids = cache.tabEntries.values().stream()
                        .map(PlayerInfoUpdatePacket.Entry::uuid).toList();
                for (int start = 0; start < uuids.size(); start += PlayerInfoRemovePacket.MAX_ENTRIES) {
                    player.sendPacket(new PlayerInfoRemovePacket(uuids.subList(start,
                            Math.min(start + PlayerInfoRemovePacket.MAX_ENTRIES, uuids.size()))));
                }
                cache.tabEntries.clear();
            }
        }
    }

    public void runScheduler(Scheduler scheduler) {
        scheduler.scheduleTask(() -> HypixelGenericLoader.getLoadedPlayers().forEach(this::updateForPlayer),
                TaskSchedule.seconds(5), TaskSchedule.seconds(3), ExecutionType.TICK_END);
    }

    void updateForPlayer(HypixelPlayer player) {
        PlayerTabCache cache = tablistEntries.computeIfAbsent(player, ignored -> new PlayerTabCache());
        synchronized (cache) {
            Map<Integer, PlayerInfoUpdatePacket.Entry> nextEntries = new LinkedHashMap<>();
            List<UUID> removedEntries = new ArrayList<>();
            List<PlayerInfoUpdatePacket.Entry> addedEntries = new ArrayList<>();
            List<PlayerInfoUpdatePacket.Entry> displayUpdates = new ArrayList<>();
            Locale locale = player.getLocale();
            boolean localeChanged = !Objects.equals(cache.locale, locale);
            RenderContext context = RenderContext.of(player);
            int slot = 0;

            for (TablistModule module : getModules()) {
                try {
                    for (TablistModule.TablistEntry entry : module.getEntries(player)) {
                        int slotIndex = slot++;
                        PlayerInfoUpdatePacket.Entry previous = cache.tabEntries.get(slotIndex);
                        TablistSkin skin = entry.registry();
                        String texture = skin.getTexture();
                        String signature = skin.getSignature();
                        Component displayName = HypixelTextRenderer.render(entry.content().asComponent(), context);
                        boolean sameSkin = previous != null
                                && Objects.equals(previous.properties().getFirst().value(), texture)
                                && Objects.equals(previous.properties().getFirst().signature(), signature);

                        if (sameSkin && Objects.equals(previous.displayName(), displayName)) {
                            nextEntries.put(slotIndex, previous);
                            if (localeChanged) displayUpdates.add(previous);
                            continue;
                        }

                        String fakeProfileName = previous == null ? getFakeProfileName(slotIndex) : previous.username();
                        UUID uuid = previous == null
                                ? UUID.nameUUIDFromBytes((player.getUuid() + "#tab#" + slotIndex)
                                        .getBytes(StandardCharsets.UTF_8))
                                : previous.uuid();
                        List<PlayerInfoUpdatePacket.Property> properties = sameSkin ? previous.properties()
                                : List.of(new PlayerInfoUpdatePacket.Property("textures", texture, signature));
                        PlayerInfoUpdatePacket.Entry updated = new PlayerInfoUpdatePacket.Entry(
                                uuid, fakeProfileName, properties, true, 0, GameMode.CREATIVE,
                                displayName, null, 1, true);

                        if (previous == null) {
                            String teamName = getTeamName(slotIndex);
                            if (cache.createdTeams.add(teamName)) {
                                player.sendPacket(new TeamsPacket(teamName, new TeamsPacket.CreateTeamAction(
                                        new TeamsPacket.Settings(
                                                Component.text(teamName),
                                                Component.text(teamName),
                                                Component.empty(),
                                                TeamsPacket.NameTagVisibility.ALWAYS,
                                                TeamsPacket.CollisionRule.ALWAYS,
                                                TeamColor.RED,
                                                (byte) 0x01),
                                        List.of(fakeProfileName))));
                            }
                        }

                        nextEntries.put(slotIndex, updated);
                        if (!sameSkin) {
                            if (previous != null) removedEntries.add(previous.uuid());
                            addedEntries.add(updated);
                        } else {
                            displayUpdates.add(updated);
                        }
                    }
                } catch (Exception _) {
                }
            }

            cache.tabEntries.forEach((slotIndex, entry) -> {
                if (!nextEntries.containsKey(slotIndex)) removedEntries.add(entry.uuid());
            });
            for (int start = 0; start < removedEntries.size(); start += PlayerInfoRemovePacket.MAX_ENTRIES) {
                player.sendPacket(new PlayerInfoRemovePacket(List.copyOf(removedEntries.subList(start,
                        Math.min(start + PlayerInfoRemovePacket.MAX_ENTRIES, removedEntries.size())))));
            }
            for (int start = 0; start < addedEntries.size(); start += PlayerInfoUpdatePacket.MAX_ENTRIES) {
                player.sendPacket(new PlayerInfoUpdatePacket(EnumSet.of(
                        PlayerInfoUpdatePacket.Action.ADD_PLAYER,
                        PlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                        PlayerInfoUpdatePacket.Action.UPDATE_LISTED), List.copyOf(addedEntries.subList(start,
                        Math.min(start + PlayerInfoUpdatePacket.MAX_ENTRIES, addedEntries.size())))));
            }
            for (int start = 0; start < displayUpdates.size(); start += PlayerInfoUpdatePacket.MAX_ENTRIES) {
                player.sendPacket(new PlayerInfoUpdatePacket(
                        EnumSet.of(PlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), List.copyOf(displayUpdates.subList(start,
                        Math.min(start + PlayerInfoUpdatePacket.MAX_ENTRIES, displayUpdates.size())))));
            }
            cache.tabEntries.clear();
            cache.tabEntries.putAll(nextEntries);
            cache.locale = locale;
        }
    }

    private static String getTeamName(int slotIndex) {
        return String.format(Locale.ROOT, "TAB%03d", slotIndex);
    }

    private static String getFakeProfileName(int slotIndex) {
        return "tab" + Integer.toString(slotIndex, 36);
    }

}
