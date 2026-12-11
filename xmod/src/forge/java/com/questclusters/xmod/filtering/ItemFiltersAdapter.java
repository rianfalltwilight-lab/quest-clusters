package com.questclusters.xmod.filtering;

import com.questclusters.xmod.QuestClustersXMod;
import dev.ftb.mods.ftbquests.api.ItemFilterAdapter;
import dev.ftb.mods.ftbquests.integration.item_filtering.ItemMatchingSystem;
import dev.latvian.mods.itemfilters.api.IItemFilter;
import dev.latvian.mods.itemfilters.api.IStringValueFilter;
import dev.latvian.mods.itemfilters.api.ItemFiltersAPI;
import dev.latvian.mods.itemfilters.api.ItemFiltersItems;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 1.20.1 Forge: connects LatvianModder's {@code Item Filters} ({@code itemfilters}) mod to FTB Quests'
 * {@link ItemMatchingSystem}, supporting all filter items ({@code tag}, {@code or}, {@code and}, {@code not},
 * {@code xor}, {@code mod}, {@code id_regex}, {@code block}, {@code weak_nbt}, {@code strong_nbt}, {@code custom}, ...)
 * as well as edit-mode "Convert to tag (Item Filters)".
 */
public final class ItemFiltersAdapter implements ItemFilterAdapter {
    private ItemFiltersAdapter() {
    }

    public static void register() {
        ItemMatchingSystem.INSTANCE.registerFilterAdapter(new ItemFiltersAdapter());
        QuestClustersXMod.LOGGER.info("FTB Quests can use Item Filters filter items in item tasks");
    }

    @Override
    public String getName() {
        return "Item Filters";
    }

    @Override
    public boolean isFilterStack(ItemStack stack) {
        return ItemFiltersAPI.isFilter(stack);
    }

    @Override
    public boolean doesItemMatch(ItemStack filterStack, ItemStack toCheck) {
        return ItemFiltersAPI.filter(filterStack, toCheck);
    }

    @Override
    public Matcher getMatcher(ItemStack filterStack) {
        IItemFilter filter = ItemFiltersAPI.getFilter(filterStack);
        return filter == null ? NO_MATCH : stack -> filter.filter(filterStack, stack);
    }

    @Override
    public ItemStack makeTagFilterStack(TagKey<Item> tag) {
        ItemStack stack = new ItemStack(ItemFiltersItems.TAG.get());
        if (stack.getItem() instanceof IStringValueFilter sv) {
            sv.setValue(stack, tag.location().toString());
        }
        return stack;
    }
}
