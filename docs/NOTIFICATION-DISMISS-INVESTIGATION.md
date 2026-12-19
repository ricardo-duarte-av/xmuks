# Notification not dismissed after reading elsewhere — investigation handoff

Status: **open** (started 2026-12-19 on the server; continue on a machine with adb and the phone).

## The bug

1. A message arrives; xmuks shows its notification.
2. Hours go by without opening it.
3. The room is read in another client (Webmuks, the gomuks web frontend on the same backend).
4. The notification on the phone **stays**.

It's unknown whether gomuks failed to push the dismissal, or xmuks got it and didn't act on it.

## What was already checked (don't redo without new data)

### gomuks (fork, `~/gomuks` on the server, image built 2026-12-16 from `b3cb3589`)
- A dismissal is raised per room in `pkg/hicli/sync.go` (~line 1284) when the room's unread
  notifications reach 0 with no new notifications, and it had some before **or** an own read
  receipt (any type, threaded or not) just came in.
- `pkg/gomuks/push.go` `SendPushNotifications` turns it into `{"dismiss":[{"room_id","read_up_to","ts"}]}`.
- Fork filter `pkg/gomuks/pushdismiss_fork.go`: a room's dismissal is pushed only if a message push
  went out for it since its last pushed dismissal (in-memory map; rooms not seen since gomuks started
  get one anyway). Nothing in it depends on elapsed time.
- Fork `pkg/gomuks/pushdelay_fork.go`: message pushes are held 5 s so a quick read cancels them.
- Dismiss-only pushes are sent with `high_priority: true`.

### Gateway (`gomuks-push`, container `gomuks-push-gateway-pusher-1` on the server)
- Passes the payload straight to FCM, `android.priority` = high/normal, no TTL or collapse key.
- Its logs, last 48 h before 2026-12-19 20:27 UTC: **no errors**. Requests under ~800 bytes are
  dismiss-only pushes; message pushes are ~1000–3000 bytes. Per push token:

  | account | token prefix | dismiss | message |
  |---|---|---|---|
  | @daedric:aguiarvieira.pt | `f-AHl1hCQ4CS` | 745 | 197 |
  | @daedric:aguiarvieira.pt | `fThCQi3YQJSU` | 745 | 197 |
  | @ricardo.duarte:aguiarvieira.pt | `f-AHl1hCQ4CS` / `cwmOWFWgQvqK` | 20 | 61 |
  | @vrkknn:vrkknn.net | `cZpre_T2SAKT` | 1027 | 1241 |

  652 of the 745 came within one hour (2026-12-18 18:xx UTC), likely a mark-all-read.
  **So gomuks does send dismissals in general.** Whether it sent the one for a stuck notification is unknown:
  the gateway can't see room IDs (payloads are encrypted), and gomuks logs pushes only at debug level.

### xmuks
- `XmuksMessagingService.onMessageReceived` → `RoomNotifier.show` → `payload.dismiss.forEach { dismissed(it.roomId) }`
  → `manager.cancel(RoomKeys.of(account, roomId), NOTIFICATION_ID)`. The tag and ID match what `post()` uses. Looks correct.
- Every push is logged as one line to `push-log.txt` in the app's external files dir:
  `account=… messages=N shown=N rings=N dismiss=N invites=N flags=… rooms=!room:xN,…`
  (but the **room IDs of dismissals are not logged**).

## Gaps found in xmuks (likely contributors, not yet confirmed as the cause)

1. **Out-of-order pushes are not handled.** `PushDismiss.ts` / `readUpTo` are parsed and ignored. A
   message push that arrives after the dismissal (FCM doesn't guarantee order, especially after Doze
   or offline) brings the notification back.
2. **No catch-up for dismissals.** `SyncRoom.dismissNotifications` (`core/protocol/.../Sync.kt:58`) is
   parsed and used nowhere. Opening the app never removes notifications of rooms read elsewhere, so a
   single lost or late push leaves a notification stuck until that room is opened in xmuks.
3. **Possible FCM deprioritization.** Dismiss pushes are high priority but never show a notification,
   and outnumber message pushes ~4:1 on the main account. FCM may downgrade such an app's
   high-priority messages to normal, and Doze then holds them. That would make dismissals late,
   not lost.

## What's needed from the phone (local session)

Next time a notification gets stuck, **note the time and the room**, then with the phone on adb:

```sh
# 1. The push log (one line per push received; times are the phone's local time)
adb shell cat /sdcard/Android/data/pt.aguiarvieira.xmuks/files/push-log.txt > push-log.txt

# 2. Is the notification still posted, and with which tag (tag = the room's key)?
adb shell dumpsys notification --noredact | grep -A3 'pkg=pt.aguiarvieira.xmuks' > notifications.txt

# 3. App standby bucket (restricted/rare buckets limit FCM high-priority delivery)
adb shell am get-standby-bucket pt.aguiarvieira.xmuks

# 4. logcat lines from the push service, if still in the buffer
adb logcat -d -s XmuksPush > logcat-push.txt
```

How to read `push-log.txt` around the time the room was read in Webmuks:
- **No line with `dismiss=` ≥ 1 for that account** → gomuks didn't send it (backend side; look at
  the fork's dismiss filter and the sync condition).
- **A `dismiss=` line, then a later `messages=` line for that room** → gap 1 (re-posted by a stale message push).
- **A `dismiss=` line long after the read** → late delivery (gap 3 / Doze).
- **A `dismiss=` line right at read time and the notification still there** → xmuks didn't cancel
  it (check the tag in `notifications.txt` against `RoomKeys.of(account, roomId)`; multi-account key mismatch?).

Server-side cross-check (only from the server): `docker logs --since 24h gomuks-push-gateway-pusher-1`,
pairing `Sent FCM request` (owner, push_token) with the `Access` line of the same `request_id`
(`request_length` < 800 = dismissal).

## Proposed xmuks changes (not started; agree with the user first)

1. **Better push logging** in `XmuksMessagingService.describe`: dismissed room IDs (and their `ts`),
   `message.priority` vs `message.originalPriority` (shows FCM deprioritization), and
   `now - message.sentTime` (delivery delay).
2. **Order check** in `RoomNotifier`: remember each room's last dismissal `ts`; don't post messages
   with `timestamp <= ts` for that room.
3. **Catch-up**: act on `dismissNotifications` in sync, and when an account's sync is up to date,
   cancel notifications of rooms whose `unread_notifications == 0`.

Rules: work on `main`, no branches; `scripts/check.sh` before every push; no local Gradle on the server.
