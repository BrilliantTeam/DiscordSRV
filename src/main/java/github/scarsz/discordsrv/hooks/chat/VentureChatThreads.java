/*
 * DiscordSRV - https://github.com/DiscordSRV/DiscordSRV
 *
 * Copyright (C) 2016 - 2024 Austin "Scarsz" Shapiro
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 */

package github.scarsz.discordsrv.hooks.chat;

import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.objects.managers.AccountLinkManager;
import github.scarsz.discordsrv.objects.managers.link.JdbcAccountLinkManager;
import github.scarsz.discordsrv.util.DiscordFormatUtil;
import github.scarsz.discordsrv.util.MessageUtil;
import github.scarsz.discordsrv.util.WebhookUtil;
import mineverse.Aust1n46.chat.channel.ChatChannel;
import mineverse.Aust1n46.chat.command.chat.Chatreply;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.dv8tion.jda.api.utils.TimeUtil;
import org.apache.commons.lang3.StringUtils;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VentureChatThreads {

    private static final long KEEP_MILLIS = TimeUnit.DAYS.toMillis(30);
    private static boolean initialized = false;

    private static Connection connection() throws SQLException {
        AccountLinkManager manager = DiscordSRV.getPlugin().getAccountLinkManager();
        if (!(manager instanceof JdbcAccountLinkManager)) {
            throw new SQLException("discord_thread needs Experiment_JdbcAccountLinkBackend to be configured");
        }
        Connection connection = ((JdbcAccountLinkManager) manager).getConnection();
        synchronized (VentureChatThreads.class) {
            if (!initialized) {
                try (PreparedStatement statement = connection.prepareStatement("create table if not exists " + table()
                        + " (thread_id bigint not null primary key, hash int not null, uuid varchar(36) not null, index threads_hash_index (hash))")) {
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement("create table if not exists " + membersTable()
                        + " (thread_id bigint not null, uuid varchar(36) not null, primary key (thread_id, uuid))")) {
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement("create table if not exists " + itemsTable()
                        + " (thread_id bigint not null, item int not null, chat blob not null, primary key (thread_id, item))")) {
                    statement.executeUpdate();
                }
                for (String table : new String[]{table(), membersTable(), itemsTable()}) {
                    try (PreparedStatement statement = connection.prepareStatement("delete from " + table + " where thread_id < ?")) {
                        statement.setLong(1, TimeUtil.getDiscordTimestamp(System.currentTimeMillis() - KEEP_MILLIS));
                        statement.executeUpdate();
                    }
                }
                initialized = true;
            }
        }
        return connection;
    }

    private static String membersTable() {
        return table() + "_members";
    }

    private static String itemsTable() {
        return table() + "_items";
    }

    private static String table() {
        String prefix = DiscordSRV.config().getString("Experiment_JdbcTablePrefix");
        return (StringUtils.isBlank(prefix) ? "" : prefix + "_") + "threads";
    }

    public static String threadName(String name, String content) {
        content = content.replaceAll("(?m)^-# .*$", "")
                .replaceAll("<ICD=\\d+\\\\?>", "")
                .replaceAll("<a?(:\\w+:)\\d+>", "$1")
                .replace(">", "").replace("\\", "")
                .trim().replaceAll("\\s*\\R\\s*", "，");
        if (content.isEmpty()) content = "[無文字內容]";
        boolean cut = content.codePointCount(0, content.length()) > 15;
        return name + "・" + (cut ? content.substring(0, content.offsetByCodePoints(0, 15)) + "..." : content);
    }

    public static String[] findQuote(String content, String format) {
        Matcher matcher = Pattern.compile("\\Q" + format
                .replace("%sender%", "\\E(?<sender>.*?)\\Q")
                .replace("%message%", "\\E(?<message>.*)\\Q") + "\\E").matcher(content);
        return matcher.find() ? new String[]{matcher.group("sender"), matcher.group("message")} : null;
    }

    static void save(String threadId, int hash, UUID owner) {
        try (PreparedStatement statement = connection().prepareStatement("insert into " + table() + " (thread_id, hash, uuid) values (?, ?, ?)")) {
            statement.setLong(1, Long.parseLong(threadId));
            statement.setInt(2, hash);
            statement.setString(3, owner.toString());
            statement.executeUpdate();
        } catch (SQLException e) {
            DiscordSRV.error("Failed to save the thread of a VentureChat message", e);
        }
    }

    static String findThread(int hash) {
        try (PreparedStatement statement = connection().prepareStatement("select thread_id from " + table() + " where hash = ? order by thread_id desc limit 1")) {
            statement.setInt(1, hash);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        } catch (SQLException e) {
            DiscordSRV.error("Failed to find the thread of a VentureChat message", e);
            return null;
        }
    }

    public static boolean isEnabled(String gameChannel) {
        ChatChannel channel = ChatChannel.getChannel(gameChannel);
        return channel != null && channel.hasDiscordThread();
    }

    static void saveItem(String threadId, String item, String chat) {
        if (!chat.contains("<chat=")) return;
        try (PreparedStatement statement = connection().prepareStatement("replace into " + itemsTable() + " (thread_id, item, chat) values (?, ?, ?)")) {
            statement.setLong(1, Long.parseLong(threadId));
            statement.setInt(2, Integer.parseInt(item));
            statement.setBytes(3, chat.getBytes(StandardCharsets.UTF_8));
            statement.executeUpdate();
        } catch (SQLException e) {
            DiscordSRV.error("Failed to save the items of a VentureChat thread", e);
        }
    }

    /**
     * Find the message as it was sent in game, whose sender tag lets InteractiveChat show the items
     */
    public static Component findItemMessage(String threadId, String content) {
        String item = WebhookUtil.findItemMarker(content);
        if (item == null) return null;
        try (PreparedStatement statement = connection().prepareStatement("select chat from " + itemsTable() + " where thread_id = ? and item = ?")) {
            statement.setLong(1, Long.parseLong(threadId));
            statement.setInt(2, Integer.parseInt(item));
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return null;
                String chat = new String(result.getBytes(1), StandardCharsets.UTF_8);
                String compressed = Chatreply.compress(chat);
                return compressed == null
                        ? DiscordFormatUtil.linkify(MessageUtil.toComponent(chat, true))
                        : MessageUtil.toComponent(compressed, true).hoverEvent(HoverEvent.showText(MessageUtil.toComponent(Chatreply.untag(chat), true)));
            }
        } catch (SQLException e) {
            DiscordSRV.error("Failed to find the items of a VentureChat thread", e);
            return null;
        }
    }

    public static void addMember(String threadId, UUID member) {
        try (PreparedStatement statement = connection().prepareStatement("insert ignore into " + membersTable() + " (thread_id, uuid) values (?, ?)")) {
            statement.setLong(1, Long.parseLong(threadId));
            statement.setString(2, member.toString());
            statement.executeUpdate();
        } catch (SQLException e) {
            DiscordSRV.error("Failed to add a member to a VentureChat thread", e);
        }
    }

    public static Set<UUID> findMembers(String threadId) {
        Set<UUID> members = new HashSet<>();
        try (PreparedStatement statement = connection().prepareStatement("select uuid from " + table() + " where thread_id = ? union select uuid from " + membersTable() + " where thread_id = ?")) {
            statement.setLong(1, Long.parseLong(threadId));
            statement.setLong(2, Long.parseLong(threadId));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) members.add(UUID.fromString(result.getString(1)));
            }
        } catch (SQLException e) {
            DiscordSRV.error("Failed to find the members of a VentureChat thread", e);
        }
        return members;
    }

}
