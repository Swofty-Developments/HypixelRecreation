package net.swofty.type.replayviewer.item.impl;

import net.minestom.server.event.trait.PlayerInstanceEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.generic.user.HypixelPlayer;
import net.swofty.type.replayviewer.item.ReplayItem;
import net.swofty.type.generic.atlas.AtlasManager;

public class SubmitVerdictItem extends ReplayItem {

    public SubmitVerdictItem() {
        super("atlas_verdict");
    }

    @Override
    public ItemStack getBlandItem() {
        return ItemStacks.named(Material.GHAST_TEAR, Text.of("<a>Submit Verdict")).build();
    }

    @Override
    public void onItemInteract(PlayerInstanceEvent event) {
        final HypixelPlayer player = (HypixelPlayer) event.getPlayer();
        AtlasManager.openVerdictMenu(player);
    }
}
