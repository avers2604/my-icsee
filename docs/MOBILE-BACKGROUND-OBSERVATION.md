# Camera events and recording lookup in β20

## Starting and stopping

Open a saved camera and choose Events. Select 30 seconds, 2, 5, 30 or 60 minutes and one of the three alert profiles. The default duration is 30 seconds and the default profile is OFF. To get Android event alerts, also enable system notifications in the dialog and grant the app permission. Background observation always requires its own visible service notification.

Start each address explicitly. The phone can listen to at most two different saved addresses across foreground and background observation. A saved alias of an active camera shares its address limit. The event feed shows each background session number and camera name. Stop a single session from that list, the camera dialog or the matching numbered action in the ongoing notification. Service notifications show each approximate end time and omit camera names and credentials.

The foreground-only dialog closes its connection when dismissed. Removing the task stops both background workers. Deleting a profile stops its worker. No boot receiver, automatic reconnect, sticky restart or wake lock is used. Observation can end early after network changes, OS intervention, failed authentication or an invalid reply. A background worker also stops if its encrypted journal cannot be written. These sessions cannot provide continuous security coverage.

## Ownership and transport

The connectedDevice foreground service is started by the visible dialog. It uses the existing Android foreground service permissions. The private broadcast receiver handles only the mute action. It cannot start a camera session. See the [foreground service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types) and [background launch restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).

ObservationAdmission reserves two independent slots and excludes the explicit HEVC diagnostic. Each worker binds the address from the saved profile before opening its socket. Concurrent attempts to bind the same address admit only one observer. The slot is released after client cleanup. A delayed stop uses its original session token and cannot affect a new occupant of the slot.

Each classic DVR-IP subscription keeps its own heartbeat, filter, journal and client. The fixed observation interval uses elapsed time. The transport watchdog allows 15 additional seconds for setup. One subscription and at most 720 heartbeats fit the longest interval at five seconds per heartbeat. The 8192 iteration limit remains in force. A hot stream can exhaust the limit before the selected time. The host login guard and network checks still apply.

## Alerts, events and recordings

History is per saved UUID and limited to 256 encrypted metadata entries within seven days. The local feed refreshes after a successful append or clear. The Reviewed action is reversible. It updates that event in the encrypted journal, including the first report of a grouped episode. Older four-field journal rows load as unreviewed. The alert policy belongs to one session. Muting applies to the selected camera for one hour, across sessions, and leaves observation and history running. The Events dialog can undo the mute. System event alerts are replaced independently per camera and expire after 60 seconds.

Tap an event or notification to request the SD archive. Lookup starts approximately ten seconds before phone receipt in the phone's local zone. The date is derived after subtracting the lead-in, including a change of day. A button can switch to the event day if the lead-in starts on the preceding day. This is a lookup hint. A camera clock offset, unavailable card, incomplete catalogue or recording gap can prevent a match.

A manual clock correction can shift the suggested time by up to one day in either direction. Enter the camera clock minus the phone clock in seconds and tap Apply before searching. This changes neither clock and is forgotten when the archive closes. If there is a gap, the nearest available point in this day’s catalogue is offered as a separate action.

The app still asks for permission to query recordings and requires valid camera credentials. If the address is busy with observation, the app offers to stop that session only. It waits for the worker to release the address before opening the form. It never silently stops another session. For nonzero event channels, confirm the camera channel list. Selecting a different verified archive channel requires explicit confirmation. No ONVIF lens-to-channel mapping is inferred.

The result highlights the approximate time and opens a bounded fragment chooser if playback is available. Overlapping matches require a choice. Playback and export are separate user actions. Select another saved address in the feed to look up the same time without carrying over the original camera's channel number. A second view is a separate lookup, not simultaneous synchronized playback.

## Manual preview and export

The fragment chooser has two controls. The start position is shared with playback. The second control sets the export end within this recording, at most 60 seconds after the start. The MP4 writer receives both boundaries. Export remains video only and can be shorter when the first keyframe is late.

Moving a control does not request any camera data. Tapping the preview button requests up to five seconds of video with an 8 MiB transfer cap. One scaled frame of up to 320 × 180 pixels and 512 KiB is shown in the chooser. Moving the start, dismissing the dialog, or a one-minute timer clears it. Catalogue thumbnails have the same one-minute lifetime and a limit of eight visible frames. Temporary video uses the existing private staging directory and cleanup rules. The thumbnail request never publishes a gallery file.

## Verification

ObservationAdmissionTest and ObservationPolicyTest cover concurrent ownership, stale releases, alias contention, the duration list, mute expiry, timezone transitions, midnight, gaps and overlapping records. AlarmHistoryTest checks backward-compatible review marks and ArchiveBrowseTest checks export bounds. EventObservation20Test checks the alarm sequence boundary. EventFeedTest checks the second-address handoff.

On physical cameras, run two explicit sessions on different addresses, then stop one from the notification and check the other continues. Verify a muted alert still reaches the local journal. Open a notification during observation, decline the stop, and repeat with confirmation. Check an event near midnight, a second channel, missing recordings, profile deletion, task removal, Wi-Fi loss and a one-hour run under screen lock. These device checks remain pending.
