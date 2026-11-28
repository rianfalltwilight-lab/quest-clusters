package com.questclusters.editor;

import com.questclusters.editor.server.ChapterTransfer;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;

/**
 * {@code /questclusters persistent set <players> <key> <value>}: writes a string into the players' persistent data
 * (shown by description placeholders). Also registered as {@code /questenhance persistent set ...} so commands and
 * scripts written for Quest Enhance keep working.
 */
public final class EditorCommands {
    private EditorCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(root("questclusters"));
        d.register(chapterCommands());
        d.register(root("questenhance"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> root(String name) {
        return Commands.literal(name).then(Commands.literal("check").requires(s -> s.hasPermission(2)).executes(ctx -> check(ctx.getSource())))
                .then(Commands.literal("persistent").requires(s -> s.hasPermission(2))
                .then(Commands.literal("set").then(Commands.argument("players", EntityArgument.players())
                        .then(Commands.argument("key", StringArgumentType.word())
                                .then(Commands.argument("value", StringArgumentType.greedyString()).executes(ctx -> {
                                    Collection<ServerPlayer> players = EntityArgument.getPlayers(ctx, "players");
                                    String key = StringArgumentType.getString(ctx, "key");
                                    String value = StringArgumentType.getString(ctx, "value");
                                    players.forEach(p -> p.getPersistentData().putString(key, value));
                                    ctx.getSource().sendSuccess(() -> Component.translatable("quest_clusters_editor.persistent.set",
                                            key, players.size()), true);
                                    return players.size();
                                }))))));
    }

    /** {@code /questclusters chapter list | export <chapter id> | import <package> [replace|copy]}. */
    private static LiteralArgumentBuilder<CommandSourceStack> chapterCommands() {
        return Commands.literal("questclusters").then(Commands.literal("chapter").requires(s -> s.hasPermission(2))
                .then(Commands.literal("list").executes(ctx -> packages(ctx.getSource())))
                .then(Commands.literal("export").then(Commands.argument("chapter", StringArgumentType.string())
                        .suggests((ctx, b) -> {
                            var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                            if (file != null) {
                                file.getAllChapters().forEach(ch -> b.suggest(com.questclusters.editor.data.NodeKeys.hex(ch.id), ch.getTitle()));
                            }
                            return b.buildFuture();
                        })
                        .executes(ctx -> export(ctx.getSource(), StringArgumentType.getString(ctx, "chapter")))))
                .then(Commands.literal("import").then(Commands.argument("package", StringArgumentType.string())
                        .suggests((ctx, b) -> {
                            var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
                            if (file != null) ChapterTransfer.exports(file).forEach(n -> b.suggest(StringArgumentType.escapeIfRequired(n)));
                            return b.buildFuture();
                        })
                        .executes(ctx -> importChapter(ctx.getSource(), StringArgumentType.getString(ctx, "package"), ChapterTransfer.Mode.NEW))
                        .then(Commands.literal("replace").executes(ctx ->
                                importChapter(ctx.getSource(), StringArgumentType.getString(ctx, "package"), ChapterTransfer.Mode.REPLACE)))
                        .then(Commands.literal("copy").executes(ctx ->
                                importChapter(ctx.getSource(), StringArgumentType.getString(ctx, "package"), ChapterTransfer.Mode.COPY))))));
    }

    private static int packages(CommandSourceStack src) {
        var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
        if (file == null) return 0;
        var names = ChapterTransfer.exports(file);
        src.sendSuccess(() -> names.isEmpty() ? Component.translatable("quest_clusters_editor.transfer.none")
                : Component.translatable("quest_clusters_editor.transfer.list", String.join(", ", names)), false);
        return names.size();
    }

    private static int export(CommandSourceStack src, String chapter) {
        var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
        if (file == null) return 0;
        Long id = com.questclusters.editor.data.NodeKeys.parseHex(chapter);
        var ch = id == null ? null : file.getChapter(id);
        if (ch == null) {
            src.sendFailure(Component.translatable("quest_clusters_editor.transfer.no_chapter", chapter));
            return 0;
        }
        try {
            var result = ChapterTransfer.export(file, ch);
            src.sendSuccess(() -> Component.translatable("quest_clusters_editor.transfer.exported", ch.getTitle(),
                    "config/ftbquests/exports/" + result.file().getFileName()), true);
            notes(src, result);
            return 1;
        } catch (ChapterTransfer.Refused e) {
            src.sendFailure(e.reason);
        } catch (Exception e) {
            QuestClustersEditor.LOGGER.error("Chapter export failed", e);
            src.sendFailure(Component.translatable("quest_clusters_editor.transfer.failed", String.valueOf(e.getMessage())));
        }
        return 0;
    }

    private static int importChapter(CommandSourceStack src, String name, ChapterTransfer.Mode mode) {
        var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
        if (file == null) return 0;
        try {
            var result = ChapterTransfer.importChapter(file, name, mode);
            // the files are in place: FTB Quests reads them again and sends the book to everybody
            //? if neoforge {
            String reload = "ftbquests reload quests";
            //?} else {
            /*String reload = "ftbquests reload"; // 2001 has no sub-commands
            *///?}
            src.getServer().getCommands().performPrefixedCommand(src.getServer().createCommandSourceStack().withSuppressedOutput(), reload);
            src.sendSuccess(() -> Component.translatable("quest_clusters_editor.transfer.imported",
                    result.file().getFileName().toString(), com.questclusters.editor.data.NodeKeys.hex(result.chapter())), true);
            notes(src, result);
            return 1;
        } catch (ChapterTransfer.Refused e) {
            src.sendFailure(e.reason);
        } catch (Exception e) {
            QuestClustersEditor.LOGGER.error("Chapter import failed", e);
            src.sendFailure(Component.translatable("quest_clusters_editor.transfer.failed", String.valueOf(e.getMessage())));
        }
        return 0;
    }

    private static void notes(CommandSourceStack src, ChapterTransfer.Result result) {
        result.notes().forEach(n -> src.sendSuccess(() -> Component.literal("• ").append(n)
                .withStyle(net.minecraft.ChatFormatting.GRAY), false));
    }

    /** {@code /questclusters check}: the book check without texture checks (the server has no resource packs). */
    private static int check(CommandSourceStack src) {
        var file = dev.ftb.mods.ftbquests.quest.ServerQuestFile.INSTANCE;
        if (file == null) return 0;
        var issues = com.questclusters.editor.data.BookCheck.run(file, com.questclusters.editor.server.ServerEditor.book(), null);
        long errors = issues.stream().filter(i -> i.level() == com.questclusters.editor.data.BookCheck.Level.ERROR).count();
        long warns = issues.stream().filter(i -> i.level() == com.questclusters.editor.data.BookCheck.Level.WARN).count();
        src.sendSuccess(() -> issues.isEmpty() ? Component.translatable("quest_clusters_editor.check.none")
                : Component.translatable("quest_clusters_editor.check.title", errors, warns, issues.size() - errors - warns), false);
        int shown = 0;
        for (var i : issues) {
            if (shown++ == 30) {
                src.sendSuccess(() -> Component.translatable("quest_clusters_editor.check.more", issues.size() - 30), false);
                break;
            }
            var color = switch (i.level()) {
                case ERROR -> net.minecraft.ChatFormatting.RED;
                case WARN -> net.minecraft.ChatFormatting.YELLOW;
                case INFO -> net.minecraft.ChatFormatting.GRAY;
            };
            String where = i.object() != 0 ? " [" + com.questclusters.data.QuestCluster.idToString(i.object()) + "]" : "";
            src.sendSuccess(() -> Component.literal("• ").append(i.text()).append(where).withStyle(color), false);
        }
        return issues.size();
    }
}
