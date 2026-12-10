package com.questclusters.platform;

import com.mojang.brigadier.StringReader;
import com.questclusters.data.ClusterStyle;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Item stack data whose form differs by version (1.21: data components, 1.20.1: the stack's NBT). */
public final class Stacks {
    private Stacks() {
    }

    /** A copy of the stack's custom data (empty if none). */
    public static CompoundTag customData(ItemStack stack) {
        return stack.getTag() == null ? new CompoundTag() : stack.getTag().copy();
    }

    /** Sets the custom data; an empty tag removes it. */
    public static void setCustomData(ItemStack stack, CompoundTag tag) {
        stack.setTag(tag.isEmpty() ? null : tag);
    }

    /** Formats a chosen stack as a compact {@code item:<id>{...}} icon string ("" if empty). */
    public static String formatItemIcon(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        CompoundTag tag = stack.getTag();
        if (tag == null || tag.isEmpty()) {
            return "item:" + id;
        }
        CompoundTag copy = tag.copy();
        if (copy.contains("Damage") && copy.getInt("Damage") == 0) {
            copy.remove("Damage");
        }
        if (copy.isEmpty()) {
            return "item:" + id;
        }
        String full = "item:" + id + copy;
        return full.length() <= ClusterStyle.MAX_ICON_LENGTH ? full : "item:" + id;
    }

    /** Parses the part after {@code item:} into an {@link ItemStack} ({@link ItemStack#EMPTY} if unknown or invalid). */
    public static ItemStack parseItemIcon(String body, HolderLookup.Provider registries) {
        if (body == null) return ItemStack.EMPTY;
        String s = body.strip();
        if (s.isEmpty()) return ItemStack.EMPTY;
        if (!s.contains(" ") || s.contains("{")) {
            try {
                var parsed = ItemParser.parseForItem(BuiltInRegistries.ITEM.asLookup(), new StringReader(s));
                Item item = parsed.item().value();
                if (item == Items.AIR) return ItemStack.EMPTY;
                ItemStack stack = new ItemStack(item);
                if (parsed.nbt() != null && !parsed.nbt().isEmpty()) {
                    stack.setTag(parsed.nbt().copy());
                }
                return stack;
            } catch (Exception ignored) {
            }
        }
        String head = s;
        int cut = findEndOfId(s);
        if (cut > 0) head = s.substring(0, cut);
        ResourceLocation rl = ResourceLocation.tryParse(head);
        if (rl == null) return ItemStack.EMPTY;
        return BuiltInRegistries.ITEM.getOptional(rl)
                .filter(it -> it != Items.AIR)
                .map(ItemStack::new)
                .orElse(ItemStack.EMPTY);
    }

    private static int findEndOfId(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '[' || c == '{') return i;
        }
        return -1;
    }
}
