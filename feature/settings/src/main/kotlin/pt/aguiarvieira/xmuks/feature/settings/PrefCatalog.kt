package pt.aguiarvieira.xmuks.feature.settings

import android.Manifest
import pt.aguiarvieira.xmuks.core.data.prefs.Pref
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs

/** Where a preference is listed. */
internal enum class Section(
    val title: Int,
) {
    Sending(R.string.section_sending),
    Timeline(R.string.section_timeline),
    Media(R.string.section_media),
    Translation(R.string.section_translation),
    RoomList(R.string.section_room_list),
    Appearance(R.string.section_appearance),
    Notifications(R.string.section_notifications),
    Calls(R.string.section_calls),
}

/** A preference as the settings screens show it. */
internal class PrefEntry(
    val pref: Pref<*>,
    val title: Int,
    val description: Int,
    val section: Section,
    /** Kept in sync with gomuks web, but nothing in xmuks reads it yet. */
    val inXmuks: Boolean = true,
    /** Runtime permissions turning it on needs (asked for then). */
    val permissions: List<String> = emptyList(),
) {
    /**
     * xmuks' own device-only setting (listed in Settings); gomuks' preferences, and xmuks' own that
     * can also be kept in the account, are listed in Preferences.
     */
    val own: Boolean get() = pref.key.startsWith("xmuks_") && PrefScope.Account !in pref.scopes
}

/** Labels for a choice's values (the rest show as they are, e.g. code themes and GIF services). */
internal val CHOICE_LABELS: Map<String?, Int> =
    mapOf(
        "default" to R.string.choice_default,
        Prefs.DEVICE_LANGUAGE to R.string.choice_device_language,
        "auto" to R.string.choice_call_auto,
        "legacy" to R.string.choice_call_legacy,
        "sticky" to R.string.choice_call_sticky,
        "yellow" to R.string.choice_tone_yellow,
        "light" to R.string.choice_tone_light,
        "medium_light" to R.string.choice_tone_medium_light,
        "medium" to R.string.choice_tone_medium,
        "medium_dark" to R.string.choice_tone_medium_dark,
        "dark" to R.string.choice_tone_dark,
        "two" to R.string.choice_lines_two,
        "three" to R.string.choice_lines_three,
    )

/** Every preference xmuks lists, in order, grouped by [Section]. */
@Suppress("MaxLineLength") // one row per preference reads better than wrapped
internal val ENTRIES: List<PrefEntry> =
    listOf(
        PrefEntry(
            Prefs.sendReadReceipts,
            R.string.pref_send_read_receipts,
            R.string.pref_send_read_receipts_desc,
            Section.Sending
        ),
        PrefEntry(
            Prefs.sendTypingNotifications,
            R.string.pref_send_typing_notifications,
            R.string.pref_send_typing_notifications_desc,
            Section.Sending
        ),
        PrefEntry(
            Prefs.sendBundledUrlPreviews,
            R.string.pref_send_bundled_url_previews,
            R.string.pref_send_bundled_url_previews_desc,
            Section.Sending,
        ),
        PrefEntry(Prefs.sendGallery, R.string.pref_send_gallery, R.string.pref_send_gallery_desc, Section.Sending),
        PrefEntry(
            Prefs.replaceSmileys,
            R.string.pref_replace_smileys,
            R.string.pref_replace_smileys_desc,
            Section.Sending,
        ),
        PrefEntry(Prefs.uploadDialog, R.string.pref_upload_dialog, R.string.pref_upload_dialog_desc, Section.Sending),
        PrefEntry(
            Prefs.hideFingerprint,
            R.string.pref_hide_fingerprint,
            R.string.pref_hide_fingerprint_desc,
            Section.Sending
        ),
        PrefEntry(
            Prefs.displayReadReceipts,
            R.string.pref_display_read_receipts,
            R.string.pref_display_read_receipts_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.hideServiceReceipts,
            R.string.pref_hide_service_receipts,
            R.string.pref_hide_service_receipts_desc,
            Section.Timeline,
        ),
        PrefEntry(
            Prefs.showHiddenEvents,
            R.string.pref_show_hidden_events,
            R.string.pref_show_hidden_events_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.showRedactedEvents,
            R.string.pref_show_redacted_events,
            R.string.pref_show_redacted_events_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.showMembershipEvents,
            R.string.pref_show_membership_events,
            R.string.pref_show_membership_events_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.showProfileChanges,
            R.string.pref_show_profile_changes,
            R.string.pref_show_profile_changes_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.showDateSeparators,
            R.string.pref_show_date_separators,
            R.string.pref_show_date_separators_desc,
            Section.Timeline
        ),
        PrefEntry(
            Prefs.renderUrlPreviews,
            R.string.pref_render_url_previews,
            R.string.pref_render_url_previews_desc,
            Section.Timeline,
        ),
        PrefEntry(
            Prefs.showMediaPreviews,
            R.string.pref_show_media_previews,
            R.string.pref_show_media_previews_desc,
            Section.Media
        ),
        PrefEntry(
            Prefs.autoplayGifs,
            R.string.pref_autoplay_gifs,
            R.string.pref_autoplay_gifs_desc,
            Section.Media
        ),
        PrefEntry(
            Prefs.showInlineImages,
            R.string.pref_show_inline_images,
            R.string.pref_show_inline_images_desc,
            Section.Media
        ),
        PrefEntry(
            Prefs.maxImageWidth,
            R.string.pref_max_image_width,
            R.string.pref_max_image_width_desc,
            Section.Media
        ),
        PrefEntry(
            Prefs.showRoomEmojiPacks,
            R.string.pref_show_room_emoji_packs,
            R.string.pref_show_room_emoji_packs_desc,
            Section.Media
        ),
        PrefEntry(
            Prefs.autoTranslate,
            R.string.pref_auto_translate,
            R.string.pref_auto_translate_desc,
            Section.Translation,
        ),
        PrefEntry(
            Prefs.translateTo,
            R.string.pref_translate_to,
            R.string.pref_translate_to_desc,
            Section.Translation,
        ),
        PrefEntry(
            Prefs.roomListPreview,
            R.string.pref_room_list_preview,
            R.string.pref_room_list_preview_desc,
            Section.RoomList
        ),
        PrefEntry(
            Prefs.pinFavorites,
            R.string.pref_pin_favorites,
            R.string.pref_pin_favorites_desc,
            Section.RoomList
        ),
        PrefEntry(
            Prefs.pinLowPriority,
            R.string.pref_pin_low_priority,
            R.string.pref_pin_low_priority_desc,
            Section.RoomList
        ),
        PrefEntry(
            Prefs.muteLowPriority,
            R.string.pref_mute_low_priority,
            R.string.pref_mute_low_priority_desc,
            Section.RoomList,
        ),
        PrefEntry(
            Prefs.alphabeticalOrder,
            R.string.pref_alphabetical_order,
            R.string.pref_alphabetical_order_desc,
            Section.RoomList
        ),
        PrefEntry(
            Prefs.roomListLines,
            R.string.pref_room_list_lines,
            R.string.pref_room_list_lines_desc,
            Section.RoomList
        ),
        PrefEntry(Prefs.unreadCount, R.string.pref_unread_count, R.string.pref_unread_count_desc, Section.RoomList),
        PrefEntry(Prefs.mentionAt, R.string.pref_mention_at, R.string.pref_mention_at_desc, Section.RoomList),
        PrefEntry(Prefs.dmMentions, R.string.pref_dm_mentions, R.string.pref_dm_mentions_desc, Section.RoomList),
        PrefEntry(Prefs.wallpaper, R.string.pref_wallpaper, R.string.pref_wallpaper_desc, Section.Appearance),
        PrefEntry(
            Prefs.roomAvatarColors,
            R.string.pref_room_avatar_colors,
            R.string.pref_room_avatar_colors_desc,
            Section.Appearance,
        ),
        PrefEntry(
            Prefs.screenCards,
            R.string.pref_screen_cards,
            R.string.pref_screen_cards_desc,
            Section.Appearance,
        ),
        PrefEntry(
            Prefs.stickerButton,
            R.string.pref_sticker_button,
            R.string.pref_sticker_button_desc,
            Section.Appearance,
        ),
        PrefEntry(Prefs.skinTone, R.string.pref_skin_tone, R.string.pref_skin_tone_desc, Section.Appearance),
        PrefEntry(Prefs.dmSound, R.string.pref_dm_sound, R.string.pref_dm_sound_desc, Section.Notifications),
        PrefEntry(
            Prefs.callNotifyRoom,
            R.string.pref_call_notify_room,
            R.string.pref_call_notify_room_desc,
            Section.Calls
        ),
        PrefEntry(Prefs.callFormat, R.string.pref_call_format, R.string.pref_call_format_desc, Section.Calls),
        PrefEntry(
            Prefs.syncContacts,
            R.string.pref_sync_contacts,
            R.string.pref_sync_contacts_desc,
            Section.Calls,
            permissions = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS),
        ),
    )
