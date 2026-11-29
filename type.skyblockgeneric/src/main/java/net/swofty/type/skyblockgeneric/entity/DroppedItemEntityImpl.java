package net.swofty.type.skyblockgeneric.entity;

import lombok.Getter;
import net.swofty.type.generic.entity.drop.VanillaItemEntity;
import net.swofty.type.skyblockgeneric.item.SkyBlockItem;
import net.swofty.type.skyblockgeneric.item.updater.NonPlayerItemUpdater;
import net.swofty.type.skyblockgeneric.user.SkyBlockPlayer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

@Getter
public class DroppedItemEntityImpl extends VanillaItemEntity {
    private static final int MAX_DROPPED_ITEMS = 51;

    @Getter
    private static final Map<SkyBlockPlayer, List<DroppedItemEntityImpl>> droppedItems = new ConcurrentHashMap<>();
    private final SkyBlockPlayer player;

    public DroppedItemEntityImpl(SkyBlockItem item, SkyBlockPlayer player) {
        super(new NonPlayerItemUpdater(item.getItemStack()).getUpdatedItem().build());

        this.player = player;

        setAutoViewable(false);

        AtomicReference<DroppedItemEntityImpl> oldest = new AtomicReference<>();
        droppedItems.compute(player, (_, items) -> {
            if (items == null) items = new CopyOnWriteArrayList<>();
            if (items.size() >= MAX_DROPPED_ITEMS) oldest.set(items.removeFirst());
            items.add(this);
            return items;
        });
        if (oldest.get() != null) oldest.get().remove();
    }

    @Override
    public void remove() {
        super.remove();
        droppedItems.computeIfPresent(player, (_, items) -> {
            items.remove(this);
            return items.isEmpty() ? null : items;
        });
    }

    public static void clearDroppedItems(SkyBlockPlayer player) {
        List<DroppedItemEntityImpl> items = droppedItems.remove(player);
        if (items != null) items.forEach(DroppedItemEntityImpl::remove);
    }

    @Override
    public void spawn() {
        super.spawn();
        addViewer(player);
    }

    @Override
    protected boolean canMergeWith(VanillaItemEntity other) {
        return other instanceof DroppedItemEntityImpl dropped && dropped.player == this.player;
    }

    public SkyBlockItem getItem() {
        return new SkyBlockItem(getItemStack());
    }
}
