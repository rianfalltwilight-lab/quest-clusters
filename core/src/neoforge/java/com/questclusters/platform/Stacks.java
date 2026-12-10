package com.questclusters.platform;

import com.mojang.brigadier.StringReader;
import com.questclusters.data.ClusterStyle;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Item stack data whose form differs by version (1.21: data components, 1.20.1: the stack's NBT). */
public final class Stacks {
    private Stacks() {
    }

    /** A copy of the stack's custom data (empty if none). */
    public static CompoundTag customData(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? new CompoundTag() : data.copyTag();
    }

    /** Sets the custom data; an empty tag removes it. */
    public static void setCustomData(ItemStack stack, CompoundTag tag) {
        if (tag.isEmpty()) stack.remove(DataComponents.CUSTOM_DATA);
        else stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /** Formats a chosen stack as a compact {@code item:<id>[...]} icon string ("" if empty). */
    public static String formatItemIcon(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        DataComponentPatch patch = stack.getComponentsPatch();
        if (patch.isEmpty() || registries == null) {
            return "item:" + id;
        }
        List<String> parts = new ArrayList<>();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        for (Map.Entry<DataComponentType<?>, Optional<?>> e : patch.entrySet()) {
            if (e.getKey() == DataComponents.DAMAGE && Integer.valueOf(0).equals(e.getValue().orElse(null))) {
                continue;
            }
            ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(e.getKey());
            if (key == null) continue;
            if (e.getValue().isEmpty()) {
                parts.add("!" + key);
                continue;
            }
            String encoded = encodeComponent(e.getKey(), e.getValue().get(), ops);
            if (encoded != null) parts.add(key + "=" + encoded);
        }
        if (parts.isEmpty()) {
            return "item:" + id;
        }
        parts.sort(String::compareTo);
        String full = "item:" + id + "[" + String.join(",", parts) + "]";
        return full.length() <= ClusterStyle.MAX_ICON_LENGTH ? full : "item:" + id;
    }

    @SuppressWarnings("unchecked")
    private static <T> String encodeComponent(DataComponentType<T> type, Object value, com.mojang.serialization.DynamicOps<Tag> ops) {
        if (type.codec() == null) return null;
        return type.codec().encodeStart(ops, (T) value).result().map(Tag::toString).orElse(null);
    }

    /** Parses the part after {@code item:} into an {@link ItemStack} ({@link ItemStack#EMPTY} if unknown or invalid). */
    public static ItemStack parseItemIcon(String body, HolderLookup.Provider registries) {
        if (body == null) return ItemStack.EMPTY;
        String s = body.strip();
        if (s.isEmpty()) return ItemStack.EMPTY;
        if (registries != null && (!s.contains(" ") || s.contains("["))) {
            try {
                var parsed = new ItemParser(registries).parse(new StringReader(s));
                ItemStack stack = new ItemStack(parsed.item());
                stack.applyComponents(parsed.components());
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
