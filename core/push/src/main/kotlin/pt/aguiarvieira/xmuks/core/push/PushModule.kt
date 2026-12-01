package pt.aguiarvieira.xmuks.core.push

import android.content.Context
import coil3.ImageLoader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.account.PushTokenSource
import pt.aguiarvieira.xmuks.core.data.account.AccountGraph
import pt.aguiarvieira.xmuks.core.data.account.AccountStarter
import pt.aguiarvieira.xmuks.core.data.account.Accounts
import pt.aguiarvieira.xmuks.core.data.account.RoomShortcutsFactory
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.push.RoomNotifications
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.network.ExecResult
import pt.aguiarvieira.xmuks.core.notify.Actions
import pt.aguiarvieira.xmuks.core.notify.RoomNotifier
import pt.aguiarvieira.xmuks.core.notify.ShortcutLabel
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PushModule {
    @Provides @Singleton
    fun pushTokens(
        accounts: Provider<Accounts>,
        scope: CoroutineScope,
    ): PushTokenSource =
        FirebaseTokens({ accounts.get().signedIn().map { it.pushRegistrar } }) { work ->
            scope.launch { runCatching { work() } }
        }

    /** Each account's shortcuts: kept in its graph. */
    @Provides @Singleton
    fun roomShortcutsFactory(
        @ApplicationContext context: Context,
        images: ImageLoader,
        accounts: Provider<Accounts>,
    ) = RoomShortcutsFactory { graph ->
        graph.scoped(PinnedShortcuts::class) {
            PinnedShortcuts(context, images, graph.mediaUrls, graph.roomAccount, { graph.roomIntent(it) }, graph.id) {
                // Rooms' labels say whose they are while there's more than one account.
                if (multiAccount(accounts)) {
                    ShortcutLabel.owner(
                        graph.store.name.value,
                        graph.roomListRepository
                            .ownProfile()
                            .first()
                            ?.userId,
                    )
                } else {
                    null
                }
            }
        }
    }

    @Provides
    fun pinnedShortcuts(graph: AccountGraph): PinnedShortcuts = graph.shortcuts as PinnedShortcuts

    @Provides @Singleton
    fun roomNotifiers(
        @ApplicationContext context: Context,
        images: ImageLoader,
        accounts: Provider<Accounts>,
    ) = RoomNotifiers(context, images) { multiAccount(accounts) }

    private fun multiAccount(accounts: Provider<Accounts>) =
        accounts
            .get()
            .registry.ids.value.size > 1

    @Provides
    fun roomNotifier(
        notifiers: RoomNotifiers,
        graph: AccountGraph,
    ): RoomNotifier = notifiers.of(graph)

    /** What runs for every account from the moment its graph is built. */
    @Provides @IntoSet
    fun pushStarter(notifiers: RoomNotifiers): AccountStarter =
        AccountStarter { graph ->
            // Home-screen and conversation shortcuts follow their room's name and avatar.
            // So does whose they are, when the account is named.
            val shortcuts = graph.shortcuts as PinnedShortcuts
            shortcuts.follow(
                combine(graph.roomListRepository.chats(), graph.store.name) { rooms, _ -> rooms },
                graph.scope
            )
            // And the account's own, its profile (the login as the account switcher shows it).
            shortcuts.followAccount(
                graph.roomListRepository.ownProfile(),
                {
                    graph.store
                        .credentials()
                        ?.let { "${it.username} · ${it.serverUrl.host}" }
                        .orEmpty()
                },
                graph.scope,
            )
            // Opening a room is reading it: its notification goes.
            graph.openRoom.onOpened = notifiers.of(graph)::clear
        }
}

/** Each account's message notifications, kept in its graph. */
class RoomNotifiers(
    private val context: Context,
    private val images: ImageLoader,
    /** Whether more than one account is signed in. */
    private val multiAccount: () -> Boolean,
) {
    fun of(graph: AccountGraph): RoomNotifier =
        graph.scoped(RoomNotifier::class) {
            RoomNotifier(
                context,
                images,
                Actions(ActionReceiver::class.java),
                // The room's `matrix:roomid/…` link, which the app opens (the same way as any Matrix link).
                roomIntent = graph::roomIntent,
                server = { graph.store.credentials()?.serverUrl },
                isDirect = { roomId ->
                    graph.roomListRepository
                        .room(roomId)
                        .first()
                        ?.isDirect
                },
                isMuted = { roomId -> graph.roomPushRules.setting(roomId).first() in MUTED },
                dmSound = { graph.preferences.value(Prefs.dmSound).first() },
                eventOf = { roomId, eventId ->
                    val params =
                        buildJsonObject {
                            put("room_id", JsonPrimitive(roomId))
                            put("event_id", JsonPrimitive(eventId))
                        }
                    (graph.exec.exec("get_event", params, ExecMode.Read) as? ExecResult.Ok)?.let {
                        runCatching { GomuksJson.decodeFromJsonElement(Event.serializer(), it.data) }.getOrNull()
                    }
                },
                account = graph.roomAccount,
                owner = { self -> if (multiAccount()) ShortcutLabel.owner(graph.store.name.value, self) else null },
            )
        }
}

/** Room settings under which mentions, @room and keywords stay silent. */
private val MUTED = setOf(RoomNotifications.MentionsAndKeywords, RoomNotifications.Off)
