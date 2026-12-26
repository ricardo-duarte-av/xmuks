package pt.aguiarvieira.xmuks.core.data.prefs

import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope.Account
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope.Device
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope.RoomAccount
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope.RoomDevice

/**
 * gomuks' preferences (web/src/api/types/preferences), same keys, defaults and scopes, so a value
 * set in either client means the same in the other. Left out: those only meaningful in a browser
 * (custom CSS, window titles, favicon, title bar colours, pointer cursor, right-click menu,
 * keyboard shortcuts, SSE, web push, Element Call), the map provider (xmuks draws Google maps) and
 * the notification sound (Android's per-conversation settings own that).
 */
@Suppress("MagicNumber") // gomuks' defaults, as they are
object Prefs {
    private val ANY = listOf(RoomDevice, RoomAccount, Device, Account)
    private val GLOBAL = listOf(Device, Account)
    private val DEVICE_GLOBAL = listOf(Device)
    private val ROOM = listOf(RoomAccount, RoomDevice)
    private val SYNCED = listOf(RoomAccount, Account)

    val sendReadReceipts = Pref.Bool("send_read_receipts", true, ANY)
    val sendTypingNotifications = Pref.Bool("send_typing_notifications", true, ANY)
    val sendBundledUrlPreviews = Pref.Bool("send_bundled_url_previews", true, ANY)
    val displayReadReceipts = Pref.Bool("display_read_receipts", true, ANY)
    val showMediaPreviews = Pref.Bool("show_media_previews", false, ANY)
    val autoplayGifs = Pref.Bool("autoplay_gifs", false, ANY)
    val showInlineImages = Pref.Bool("show_inline_images", true, ANY)
    val showInviteAvatars = Pref.Bool("show_invite_avatars", false, GLOBAL)
    val codeBlockLineWrap = Pref.Bool("code_block_line_wrap", false, ANY)
    val codeBlockTheme = Pref.Choice("code_block_theme", "auto", ANY, CODE_BLOCK_THEMES)
    val showHiddenEvents = Pref.Bool("show_hidden_events", true, ANY)
    val showRedactedEvents = Pref.Bool("show_redacted_events", true, ANY)
    val showMembershipEvents = Pref.Bool("show_membership_events", true, ANY)
    val showProfileChanges = Pref.Bool("show_profile_changes", true, ANY)
    val renderUrlPreviews = Pref.Bool("render_url_previews", true, ANY)
    val smallReplies = Pref.Bool("small_replies", false, ANY)
    val smallThreads = Pref.Bool("small_threads", true, ANY)
    val showDateSeparators = Pref.Bool("show_date_separators", true, ANY)
    val showRoomEmojiPacks = Pref.Bool("show_room_emoji_packs", true, ANY)
    val uploadDialog = Pref.Bool("upload_dialog", true, ANY)
    val hideFingerprint = Pref.Bool("hide_fingerprint", false, ANY)
    val gifProvider = Pref.Choice("gif_provider", "klipy", ANY, listOf("giphy", "tenor", "klipy"))
    val maxImageWidth = Pref.Number("max_image_width", 320, ANY)
    val roomListPreview = Pref.Bool("room_list_preview", true, ANY)
    val roomListStyle = Pref.Choice("room_list_style", "default", GLOBAL, listOf("compact", "default", "spacious"))
    val pinFavorites = Pref.Bool("pin_favorites", false, GLOBAL)
    val pinLowPriority = Pref.Bool("pin_low_priority", false, GLOBAL)
    val muteLowPriority = Pref.Bool("mute_low_priority", false, GLOBAL)
    val alphabeticalOrder = Pref.Bool("alphabetical_order", false, GLOBAL)
    val roomViewType =
        Pref.Choice(
            "room_view_type",
            null,
            ROOM,
            listOf(null, "", "m.space", "org.matrix.msc3417.call", "fi.mau.msc2545.image_pack"),
        )
    val lowBandwidth = Pref.Bool("low_bandwidth", false, DEVICE_GLOBAL)

    /**
     * xmuks' own: read receipts of a room's service members (bots, such as a bridge's, named in its
     * `io.element.functional_members` / `m.member_hints` state) aren't shown. Settable in every
     * scope, a room's own included; also kept in the account (gomuks web keeps keys it doesn't
     * know when it writes its own), so every device running xmuks follows it.
     */
    val hideServiceReceipts = Pref.Bool("xmuks_hide_service_receipts", false, ANY)

    /**
     * xmuks' own: others' messages are translated (to [translateTo]) without asking, when their
     * language is already on the phone. Kept in the account only, for all rooms or for one.
     */
    val autoTranslate = Pref.Bool("xmuks_auto_translate", false, SYNCED)

    /**
     * xmuks' own: the picture behind a room's messages, for all rooms or for one, which its colours
     * come from too. Uploaded, it's in the account (`mxc://`; an empty value on a room is "none
     * here"); kept on the phone, it's a file only this device's scopes name.
     */
    val wallpaper = Pref.Picture("xmuks_wallpaper", ANY)

    // xmuks' own settings, not gomuks': kept on this device and global only — never in the
    // account (gomuks web would meet keys it doesn't know), never per room. (The exceptions above
    // are timeline preferences, listed with gomuks' in Preferences, a room's included.)

    /** A room takes its colours from its wallpaper, or without one from its avatar. */
    val roomAvatarColors = Pref.Bool("xmuks_room_avatar_colors", true, DEVICE_GLOBAL)

    /** Screens as rounded cards on a tinted ground, as before 0.0.69, instead of flat bars. */
    val screenCards = Pref.Bool("xmuks_screen_cards", false, DEVICE_GLOBAL)

    /** Starting a group call tells the room (a "call started" notification). */
    val callNotifyRoom = Pref.Bool("xmuks_call_notify_room", true, DEVICE_GLOBAL)

    /** Files picked or shared together go as one MSC4274 gallery, not a message each. */
    val sendGallery = Pref.Bool("xmuks_send_gallery", false, DEVICE_GLOBAL)

    /**
     * xmuks' own: how our call membership is sent. "auto" follows the call (whatever its members
     * use; a new call uses sticky events where the server has them), or force one.
     */
    val callFormat = Pref.Choice("xmuks_call_format", "auto", DEVICE_GLOBAL, listOf("auto", "legacy", "sticky"))

    /** xmuks' own: DM partners as phone contacts (Message, Voice call, Video call). */
    val syncContacts = Pref.Bool("xmuks_sync_contacts", false, DEVICE_GLOBAL)

    /** The room list's quiet unread dot becomes the number of unread messages. */
    val unreadCount = Pref.Bool("xmuks_unread_count", false, DEVICE_GLOBAL)

    /** Room list rows: the name and a one-line preview ("two"), or a two-line preview ("three"). */
    val roomListLines = Pref.Choice("xmuks_room_list_lines", "two", DEVICE_GLOBAL, listOf("two", "three"))

    /** A mention keeps the plain badge colour, marked by an @ beside it instead. */
    val mentionAt = Pref.Bool("xmuks_mention_at", false, DEVICE_GLOBAL)

    /** In a DM, every unread message counts as a mention. */
    val dmMentions = Pref.Bool("xmuks_dm_mentions", false, DEVICE_GLOBAL)

    /**
     * A DM's messages notify with sound whatever the push rules say (unless the room is muted):
     * the default rules only sound in a two-member DM, so a bridged one, with its bot, stays silent.
     */
    val dmSound = Pref.Bool("xmuks_dm_sound", true, DEVICE_GLOBAL)

    /** The composer has a sticker button of its own beside the emoji one, instead of one for both. */
    val stickerButton = Pref.Bool("xmuks_sticker_button", false, DEVICE_GLOBAL)

    /** Text smileys typed in the message box become emoji: `:)` → 🙂, `-_-` → 😑. */
    val replaceSmileys = Pref.Bool("xmuks_replace_smileys", false, DEVICE_GLOBAL)

    /** The skin tones, lightest first: the n-th is the modifier U+1F3FB + n. */
    val skinTones = listOf("light", "medium_light", "medium", "medium_dark", "dark")

    /**
     * The tone emoji with skin tones take unless another is picked: "yellow" (the default), or one of
     * the five Fitzpatrick tones, lightest first ([skinTones], declared first so it is set by then).
     */
    val skinTone = Pref.Choice("xmuks_skin_tone", "yellow", DEVICE_GLOBAL, listOf("yellow") + skinTones)

    /** [translateTo]: whatever language the phone is in. */
    const val DEVICE_LANGUAGE = "device"

    /** The language messages are translated to: the phone's, or one of those ML Kit translates. */
    val translateTo =
        Pref.Choice(
            "xmuks_translate_to",
            DEVICE_LANGUAGE,
            DEVICE_GLOBAL,
            listOf(DEVICE_LANGUAGE) + TRANSLATED_LANGUAGES
        )

    /** Every preference, in gomuks' order (its settings screen's). */
    val all: List<Pref<*>> =
        listOf(
            sendReadReceipts,
            sendTypingNotifications,
            sendBundledUrlPreviews,
            displayReadReceipts,
            showMediaPreviews,
            autoplayGifs,
            showInlineImages,
            showInviteAvatars,
            codeBlockLineWrap,
            codeBlockTheme,
            showHiddenEvents,
            showRedactedEvents,
            showMembershipEvents,
            showProfileChanges,
            renderUrlPreviews,
            smallReplies,
            smallThreads,
            showDateSeparators,
            showRoomEmojiPacks,
            uploadDialog,
            hideFingerprint,
            gifProvider,
            maxImageWidth,
            roomListPreview,
            roomListStyle,
            pinFavorites,
            pinLowPriority,
            muteLowPriority,
            alphabeticalOrder,
            roomViewType,
            lowBandwidth,
        )
}

/** ML Kit's languages, by its codes. */
private val TRANSLATED_LANGUAGES =
    """
        af ar be bg bn ca cs cy da de el en eo es et fa fi fr ga gl gu he hi hr ht hu id is it ja
        ka kn ko lt lv mk mr ms mt nl no pl pt ro ru sk sl sq sv sw ta te th tl tr uk ur vi zh
    """.trim().split(Regex("\\s+"))

/** Chroma's styles, as gomuks lists them ("auto" follows the theme). */
private val CODE_BLOCK_THEMES =
    listOf(
        "auto",
        "abap",
        "algol_nu",
        "algol",
        "arduino",
        "autumn",
        "average",
        "base16-snazzy",
        "borland",
        "bw",
        "catppuccin-frappe",
        "catppuccin-latte",
        "catppuccin-macchiato",
        "catppuccin-mocha",
        "colorful",
        "doom-one2",
        "doom-one",
        "dracula",
        "emacs",
        "friendly",
        "fruity",
        "github-dark",
        "github",
        "gruvbox-light",
        "gruvbox",
        "hrdark",
        "hr_high_contrast",
        "igor",
        "lovelace",
        "manni",
        "modus-operandi",
        "modus-vivendi",
        "monokailight",
        "monokai",
        "murphy",
        "native",
        "nord",
        "onedark",
        "onesenterprise",
        "paraiso-dark",
        "paraiso-light",
        "pastie",
        "perldoc",
        "pygments",
        "rainbow_dash",
        "rose-pine-dawn",
        "rose-pine-moon",
        "rose-pine",
        "rrt",
        "solarized-dark256",
        "solarized-dark",
        "solarized-light",
        "swapoff",
        "tango",
        "tokyonight-day",
        "tokyonight-moon",
        "tokyonight-night",
        "tokyonight-storm",
        "trac",
        "vim",
        "vs",
        "vulcan",
        "witchhazel",
        "xcode-dark",
        "xcode",
    )
