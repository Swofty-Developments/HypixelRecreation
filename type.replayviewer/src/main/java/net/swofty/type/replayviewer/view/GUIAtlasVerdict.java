package net.swofty.type.replayviewer.view;

import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.Material;
import net.swofty.commons.text.Text;
import net.swofty.type.generic.atlas.AtlasCase;
import net.swofty.type.generic.atlas.AtlasManager;
import net.swofty.type.generic.atlas.AtlasVerdict;
import net.swofty.type.generic.gui.inventory.ItemStacks;
import net.swofty.type.generic.gui.v2.DefaultState;
import net.swofty.type.generic.gui.v2.StatelessView;
import net.swofty.type.generic.gui.v2.ViewConfiguration;
import net.swofty.type.generic.gui.v2.ViewLayout;
import net.swofty.type.generic.gui.v2.context.ViewContext;

import java.util.List;

public class GUIAtlasVerdict extends StatelessView {
    private final AtlasCase atlasCase;

    public GUIAtlasVerdict(AtlasCase atlasCase) {
        this.atlasCase = atlasCase;
    }

    @Override
    public ViewConfiguration<DefaultState> configuration() {
        return ViewConfiguration.withText((_, _) -> Text.of("<8>Atlas Verdict - {}", atlasCase.reason()), InventoryType.CHEST_6_ROW);
    }

    @Override
    public void layout(ViewLayout<DefaultState> layout, DefaultState state, ViewContext ctx) {
        String reason = atlasCase.reason();
        layout.slot(13, ItemStacks.item(
                Material.BOOK,
                Text.of("<a>{}", reason),
                List.of()
        ));

        layout.slot(30, ItemStacks.item(
                Material.PURPLE_TERRACOTTA,
                Text.of("<a>Insufficient Evidence"),
                List.of(
                        Text.of("<7>There is insufficient evidence that"),
                        Text.of("<7>the suspect was {}.", reason)
                )
        ), (_, c) -> AtlasManager.submitViewedVerdict(c.player(), atlasCase, AtlasVerdict.INSUFFICIENT_EVIDENCE));

        layout.slot(32, ItemStacks.item(
                Material.BLUE_TERRACOTTA,
                Text.of("<a>Evident Without Doubt"),
                List.of(
                        Text.of("<7>The suspect was {}", reason),
                        Text.of("<7>without any doubt.")
                )
        ), (_, c) -> AtlasManager.submitViewedVerdict(c.player(), atlasCase, AtlasVerdict.EVIDENT_WITHOUT_DOUBT));
    }
}
