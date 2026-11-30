package net.swofty.type.skyblockgeneric.user;

import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.swofty.commons.skyblock.statistics.ItemStatistic;
import net.swofty.commons.skyblock.statistics.ItemStatistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SkyBlockPlayerStatisticsTest {
    @BeforeAll
    static void initialize() {
        MinecraftServer.init();
    }

    @Test
    void maxHealthUsesTheProvidedRegularStatistics() {
        TestPlayer player = new TestPlayer();
        try {
            ItemStatistics statistics = ItemStatistics.builder()
                    .withBase(ItemStatistic.HEALTH, 275D)
                    .withBase(ItemStatistic.DEFENSE, 140D)
                    .withBase(ItemStatistic.INTELLIGENCE, 80D)
                    .withBase(ItemStatistic.SPEED, 125D)
                    .build();

            assertEquals(275F, player.getMaxHealth(statistics));
            assertEquals(140D, statistics.getOverall(ItemStatistic.DEFENSE));
            assertEquals(80D, statistics.getOverall(ItemStatistic.INTELLIGENCE));
            assertEquals(125D, statistics.getOverall(ItemStatistic.SPEED));
        } finally {
            player.remove();
        }
    }

    private static final class TestPlayer extends SkyBlockPlayer {
        private final Instance testInstance = MinecraftServer.getInstanceManager().createInstanceContainer();

        private TestPlayer() {
            super(new GameProfile(UUID.randomUUID(), "StatsTest"), new PlayerConnection() {
                @Override
                public void sendPacket(SendablePacket packet) {
                }

                @Override
                public SocketAddress getRemoteAddress() {
                    return new InetSocketAddress(0);
                }
            });
        }

        @Override
        public Instance getInstance() {
            return testInstance;
        }
    }
}
