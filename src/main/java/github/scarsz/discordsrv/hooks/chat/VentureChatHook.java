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

import com.comphenix.protocol.events.PacketContainer;
import github.scarsz.discordsrv.Debug;
import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.api.events.VentureChatMessagePostProcessEvent;
import github.scarsz.discordsrv.api.events.VentureChatMessagePreProcessEvent;
import github.scarsz.discordsrv.listeners.DiscordChatListener;
import github.scarsz.discordsrv.util.*;
import mineverse.Aust1n46.chat.MineverseChat;
import mineverse.Aust1n46.chat.api.MineverseChatPlayer;
import mineverse.Aust1n46.chat.api.events.VentureChatEvent;
import mineverse.Aust1n46.chat.api.events.VentureChatThreadEvent;
import mineverse.Aust1n46.chat.channel.ChatChannel;
import mineverse.Aust1n46.chat.command.chat.Chatreply;
import mineverse.Aust1n46.chat.utilities.Format;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.concrete.ThreadChannel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.apache.commons.lang3.StringUtils;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.plugin.Plugin;
import org.json.JSONObject;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class VentureChatHook implements ChatHook {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVentureChat(VentureChatEvent event) {
        boolean shouldUseBungee = DiscordSRV.config().getBoolean("VentureChatBungee");

        ChatChannel chatChannel = event.getChannel();
        if (chatChannel == null) {
            // uh oh, ok then
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Received VentureChatEvent with a null channel");
            return;
        }

        boolean bungeeSend = event.isBungee();
        boolean bungeeReceive = !bungeeSend && chatChannel.getBungee();

        if (shouldUseBungee) {
            // event will fire again when received. don't want to process it twice for the sending server
            if (bungeeSend) {
                DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Received a VentureChat event that it to be sent to BungeeCord, ignoring due to VentureChatBungee being enabled");
                return;
            }
        } else {
            // since bungee compatability is disabled, we don't care about messages that we receive
            if (bungeeReceive) {
                DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Received a VentureChat event from BungeeCord, ignoring due to VentureChatBungee being disabled");
                return;
            }
        }

        String message = event.getChat();
        MineverseChatPlayer chatPlayer = event.getMineverseChatPlayer();
        DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Received a VentureChatEvent (player: " + (chatPlayer != null ? chatPlayer.getName() : "null") + ")");

        if (chatPlayer != null) {
            Player player = chatPlayer.getPlayer();
            if (player != null) {
                // these events are never cancelled
                Runnable send = () -> DiscordSRV.getPlugin().processChatMessage(player, event.getChat(), event.getChannel().getName(), false, event);
                if (chatChannel.hasDiscordThread()) {
                    WebhookUtil.withDelivery(null, delivered -> openThread(delivered, event.getChannel(), event.getHash(), player.getUniqueId()), null, send);
                } else {
                    send.run();
                }
                return;
            }
        }

        if (!shouldUseBungee) {
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Received a VentureChat message with a null MineverseChatPlayer or Player (and BungeeCord is disabled)");
            return;
        }

        // Below is copied from DiscordSRV#processChatMessage for supporting messages with no player

        DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Processing VentureChat message without a Player object" + (bungeeReceive ? " (a BungeeCord receive)" : " (not a BungeeCord receive)"));
        if (!DiscordSRV.config().getBoolean("DiscordChatChannelMinecraftToDiscord")) {
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "A VentureChat message was received but it was not delivered to Discord because DiscordChatChannelMinecraftToDiscord is false");
            return;
        }

        String prefix = DiscordSRV.config().getString("DiscordChatChannelPrefixRequiredToProcessMessage");
        if (!MessageUtil.strip(message).startsWith(prefix)) {
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "A VentureChat message was received but it was not delivered to Discord because the message didn't start with \"" + prefix + "\" (DiscordChatChannelPrefixRequiredToProcessMessage): \"" + message + "\"");
            return;
        }

        String channel = chatChannel.getName();

        VentureChatMessagePreProcessEvent preEvent = DiscordSRV.api.callEvent(new VentureChatMessagePreProcessEvent(channel, message, event));
        if (preEvent.isCancelled()) {
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "VentureChatMessagePreProcessEvent was cancelled, message send aborted");
            return;
        }
        channel = preEvent.getChannel(); // update channel from event in case any listeners modified it
        message = preEvent.getMessage(); // update message from event in case any listeners modified it

        String userPrimaryGroup = event.getPlayerPrimaryGroup();
        if (userPrimaryGroup.equals("default")) userPrimaryGroup = "";

        boolean hasGoodGroup = StringUtils.isNotBlank(userPrimaryGroup);

        // capitalize the first letter of the user's primary group to look neater
        if (hasGoodGroup) userPrimaryGroup = userPrimaryGroup.substring(0, 1).toUpperCase() + userPrimaryGroup.substring(1);

        boolean reserializer = DiscordSRV.config().getBoolean("Experiment_MCDiscordReserializer_ToDiscord");

        String username = event.getUsername();
        String formatUsername = username;
        if (!reserializer) formatUsername = DiscordUtil.escapeMarkdown(username);

        String discordMessage = (hasGoodGroup
                ? LangUtil.Message.CHAT_TO_DISCORD.toString()
                : LangUtil.Message.CHAT_TO_DISCORD_NO_PRIMARY_GROUP.toString())
                .replaceAll("%time%|%date%", TimeUtil.timeStamp())
                .replace("%channelname%", channel != null ? channel.substring(0, 1).toUpperCase() + channel.substring(1) : "")
                .replace("%primarygroup%", userPrimaryGroup)
                .replace("%username%", formatUsername);
        discordMessage = PlaceholderUtil.replacePlaceholdersToDiscord(discordMessage);

        String displayName = MessageUtil.strip(event.getNickname());
        if (reserializer) {
            message = MessageUtil.reserializeToDiscord(MessageUtil.toComponent(message));
        } else {
            displayName = DiscordUtil.escapeMarkdown(displayName);
        }

        discordMessage = discordMessage
                .replace("%displayname%", displayName)
                .replace("%message%", message);
        String quote = getReplyQuote(event);

        if (!reserializer) discordMessage = MessageUtil.strip(discordMessage);

        if (DiscordSRV.config().getBoolean("DiscordChatChannelTranslateMentions")) {
            discordMessage = DiscordUtil.convertMentionsFromNames(discordMessage, DiscordSRV.getPlugin().getMainGuild());
        } else {
            discordMessage = discordMessage.replace("@", "@\u200B"); // zero-width space
            message = message.replace("@", "@\u200B"); // zero-width space
        }

        VentureChatMessagePostProcessEvent postEvent = DiscordSRV.api.callEvent(new VentureChatMessagePostProcessEvent(channel, quote + discordMessage, event, preEvent.isCancelled()));
        if (postEvent.isCancelled()) {
            DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "VentureChatMessagePostProcessEvent was cancelled, message send aborted");
            return;
        }
        channel = postEvent.getChannel(); // update channel from event in case any listeners modified it
        discordMessage = postEvent.getProcessedMessage(); // update message from event in case any listeners modified it

        if (!DiscordSRV.config().getBoolean("Experiment_WebhookChatMessageDelivery")) {
            if (channel == null) {
                DiscordUtil.sendMessage(DiscordSRV.getPlugin().getOptionalTextChannel("global"), discordMessage);
            } else {
                DiscordUtil.sendMessage(DiscordSRV.getPlugin().getDestinationTextChannelForGameChannelName(channel), discordMessage);
            }
        } else {
            if (channel == null) channel = DiscordSRV.getPlugin().getOptionalChannel("global");

            TextChannel destinationChannel = DiscordSRV.getPlugin().getDestinationTextChannelForGameChannelName(channel);
            if (destinationChannel == null) {
                DiscordSRV.debug(Debug.MINECRAFT_TO_DISCORD, "Failed to find Discord channel to forward message from game channel " + channel);
                return;
            }

            if (!DiscordUtil.checkPermission(destinationChannel.getGuild(), Permission.MANAGE_WEBHOOKS)) {
                DiscordSRV.error("Couldn't deliver chat message as webhook because the bot lacks the \"Manage Webhooks\" permission.");
                return;
            }

            message = PlaceholderUtil.replacePlaceholdersToDiscord(message);
            if (!reserializer) message = MessageUtil.strip(message);

            if (DiscordSRV.config().getBoolean("DiscordChatChannelTranslateMentions")) message = DiscordUtil.convertMentionsFromNames(message, DiscordSRV.getPlugin().getMainGuild());
            message = quote + message;

            String webhookUsername = DiscordSRV.config().getString("Experiment_WebhookChatMessageUsernameFormat")
                    .replaceAll("(?:%displayname%)|(?:%username%)", username);
            webhookUsername = PlaceholderUtil.replacePlaceholders(webhookUsername);
            webhookUsername = MessageUtil.strip(webhookUsername);

            UUID uuid = chatPlayer != null ? chatPlayer.getUUID() : null;
            OfflinePlayer offlinePlayer = uuid != null ? Bukkit.getOfflinePlayer(uuid) : null;
            if (offlinePlayer != null) {
                String name = chatPlayer.getNickname() != null ? chatPlayer.getNickname() : chatPlayer.getName();
                WebhookUtil.deliverMessage(destinationChannel, offlinePlayer, name, message, (Collection<? extends MessageEmbed>) null);
            } else {
                //noinspection ConstantConditions
                WebhookUtil.deliverMessage(destinationChannel, webhookUsername, DiscordSRV.getAvatarUrl(username, uuid), message, (Collection<? extends MessageEmbed>) null);
            }
        }
    }

    private static void openThread(JSONObject delivered, ChatChannel chatChannel, int hash, UUID owner) {
        if (delivered == null) return;
        TextChannel channel = DiscordSRV.getPlugin().getDestinationTextChannelForGameChannelName(chatChannel.getName());
        if (channel == null) return;
        String name = delivered.getJSONObject("author").getString("username");
        String id = delivered.getString("id");
        VentureChatThreads.save(id, hash, owner);
        channel.createThreadChannel(VentureChatThreads.threadName(name, delivered.optString("content")), id)
                .setAutoArchiveDuration(ThreadChannel.AutoArchiveDuration.TIME_24_HOURS)
                .flatMap(thread -> thread.sendMessage(LangUtil.Message.CHAT_TO_DISCORD_THREAD.toString().replace("%name%", name)))
                .queue(null, error -> DiscordSRV.error("Failed to create a thread in #" + channel.getName() + ": " + error.getMessage()));
    }

    @EventHandler
    public void onThreadReply(VentureChatThreadEvent event) {
        Player player = event.getPlayer();
        String threadId = event.getThreadId().isEmpty() ? VentureChatThreads.findThread(event.getHash()) : event.getThreadId();
        if (threadId == null) {
            event.failed();
            return;
        }
        VentureChatThreads.addMember(threadId, player.getUniqueId());
        WebhookUtil.withDelivery(threadId, delivered -> {
            if (delivered == null) event.failed();
        }, item -> VentureChatThreads.saveItem(threadId, item, event.getChat()), () -> DiscordSRV.getPlugin().processChatMessage(player, event.getChat(), event.getChannel().getName(), false, event));
    }

    @Override
    public String getReplyQuote(Event event) {
        String[] reply = event instanceof VentureChatEvent ? ((VentureChatEvent) event).getReply() : null;
        if (event instanceof VentureChatThreadEvent && !((VentureChatThreadEvent) event).getThreadId().isEmpty()) reply = ((VentureChatThreadEvent) event).getReply();
        if (reply == null) return "";
        return LangUtil.Message.CHAT_TO_DISCORD_REPLY.toString()
                .replace("%sender%", escapeDiscord(MessageUtil.strip(reply.length > 2 ? reply[2] : reply[0])))
                .replace("%message%", escapeDiscord(Chatreply.preview(reply[1]))) + "\n";
    }

    private static String escapeDiscord(String text) {
        return DiscordUtil.escapeMarkdown(text).replace("@", "@\u200B");
    }

    private static String[] describe(Message message) {
        if (message == null) return null;
        String name = message.getMember() != null ? message.getMember().getEffectiveName() : message.getAuthor().getEffectiveName();
        String text = MessageUtil.toLegacy(DiscordChatListener.toMinecraft(message));
        if (StringUtils.isBlank(MessageUtil.strip(text))) text = message.getAttachments().stream().map(Message.Attachment::getFileName).collect(Collectors.joining(" "));
        return new String[]{MessageUtil.strip(name), text};
    }

    @Override
    public void broadcastMessageToChannel(String channel, Component component) {
        broadcastMessageToChannel(channel, component, null);
    }

    @Override
    public void broadcastMessageToChannel(String channel, Component component, Message source) {
        String[] discord = describe(source);
        ChatChannel chatChannel = ChatChannel.getChannel(channel); // case in-sensitive
        if (chatChannel == null) {
            DiscordSRV.debug(Debug.DISCORD_TO_MINECRAFT, "Attempted to broadcast message to channel \"" + channel + "\" but the channel doesn't exist (returned null); aborting message send");
            return;
        }
        boolean thread = source != null && source.getChannelType().isThread();
        Set<UUID> members = thread ? VentureChatThreads.findMembers(source.getChannelId()) : null;
        String legacy = MessageUtil.toLegacy(component);

        String channelColor = null;
        try {
            channelColor = ChatColor.valueOf(chatChannel.getColor().toUpperCase()).toString();
        } catch (Exception ignored) {
            // if it has a section sign it's probably a already formatted color
            if (chatChannel.getColor().contains(MessageUtil.LEGACY_SECTION.toString())) {
                channelColor = MessageUtil.translateLegacy(chatChannel.getColor());
            }
        }

        String format = LangUtil.Message.CHAT_CHANNEL_MESSAGE.toString()
                .replace("%channelname%", chatChannel.getName())
                .replace("%channelnickname%", chatChannel.getAlias())
                .replace("%channelcolor%", MessageUtil.translateLegacy(channelColor != null ? channelColor : ""));
        String message = format.replace("%message%", legacy);
        Component formatted = MessageUtil.toComponent(format, true).replaceText(TextReplacementConfig.builder()
                .matchLiteral("%message%").once().replacement(component).build());

        if (!thread && DiscordSRV.config().getBoolean("VentureChatBungee") && chatChannel.getBungee()) {
            String translatedMessage = MessageUtil.toLegacy(inlineLinkTargets(formatted));
            if (chatChannel.isFiltered()) translatedMessage = Format.FilterChat(translatedMessage);
            MineverseChat.sendDiscordSRVPluginMessage(chatChannel.getName(), translatedMessage, discord);
            DiscordSRV.debug(Debug.DISCORD_TO_MINECRAFT, "Sent a message to VentureChat via BungeeCord (channel: " + chatChannel.getName() + ")");
        } else {
            List<MineverseChatPlayer> playersToNotify = MineverseChat.onlinePlayers.stream()
                    .filter(p -> thread ? members.contains(p.getUUID()) : p.getListening().contains(chatChannel.getName()))
                    .filter(p -> !chatChannel.hasPermission() || p.getPlayer().hasPermission(chatChannel.getPermission()))
                    .collect(Collectors.toList());
            String text = PIXEL_IMAGE.matcher(message).replaceAll("");
            String filteredText = chatChannel.isFiltered() ? Format.FilterChat(text) : text;
            String filteredMessage = filteredText.equals(text) ? message : filteredText;
            Component filteredComponent = chatChannel.isFiltered()
                    ? formatted.replaceText(TextReplacementConfig.builder().match(ANY_TEXT).replacement((match, builder) -> builder.content(Format.FilterChat(match.group()))).build())
                    : formatted;
            for (MineverseChatPlayer player : playersToNotify) {
                boolean filter = player.hasFilter() && chatChannel.isFiltered();
                String playerMessage = filter ? filteredMessage : message;
                Component playerComponent = filter ? filteredComponent : formatted;

                String componentJson = GsonComponentSerializer.gson().serialize(playerComponent);
                int hash = (playerMessage.replaceAll("(§([a-z0-9]))", "")).hashCode();
                String json = discord == null ? "[\"\"," + componentJson + "]" : Chatreply.discord(componentJson, hash, discord[0], discord[1], chatChannel, thread ? source.getChannelId() : source.getId());
                String finalJSON = Format.formatModerationGUI(json, player.getPlayer(), "Discord", chatChannel.getName(), hash);
                PacketContainer packet = Format.createPacketPlayOutChat(finalJSON);
                Format.sendPacketPlayOutChat(player.getPlayer(), packet);
            }

            PlayerUtil.notifyPlayersOfMentions(player ->
                            playersToNotify.stream()
                                    .map(MineverseChatPlayer::getPlayer)
                                    .collect(Collectors.toList())
                                    .contains(player),
                    message
            );
        }
    }

    private static final Pattern PIXEL_IMAGE = Pattern.compile("(?:§.)*[\uEE00-\uEF0D\uF100-\uF240]+");
    private static final Pattern ANY_TEXT = Pattern.compile("[\\s\\S]+");

    private static Component inlineLinkTargets(Component component) {
        ClickEvent click = component.clickEvent();
        if (component instanceof TextComponent && click != null && click.action() == ClickEvent.Action.OPEN_URL
                && !((TextComponent) component).content().equals(click.value())) {
            component = ((TextComponent) component).content(((TextComponent) component).content() + " (" + click.value() + ")");
        }
        return component.children(component.children().stream().map(VentureChatHook::inlineLinkTargets).collect(Collectors.toList()));
    }

    @Override
    public Plugin getPlugin() {
        return PluginUtil.getPlugin("VentureChat");
    }

}
