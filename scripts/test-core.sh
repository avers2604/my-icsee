#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
kotlinc core/src/main/kotlin/myicsee/core/*.kt core/src/test/kotlin/myicsee/core/*.kt -include-runtime -d "$tmp/core-test.jar"
java -cp "$tmp/core-test.jar" myicsee.core.CoreTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DiscoveryTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ProfileSelectionTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DvripAttemptGuardTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DvripCipherTestKt
java -cp "$tmp/core-test.jar" myicsee.core.G711AlawTestKt
java -cp "$tmp/core-test.jar" myicsee.core.LensPairTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ActiveLensTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ChannelPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.QualityProfilesTestKt
java -cp "$tmp/core-test.jar" myicsee.core.XmArchiveTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveVideoTestKt
java -cp "$tmp/core-test.jar" myicsee.core.XmResyncTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchivePlaybackWireTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveClockTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveAudioTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveNavigationTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveTimelineTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveExportTestKt
java -cp "$tmp/core-test.jar" myicsee.core.AlarmJournalTestKt
java -cp "$tmp/core-test.jar" myicsee.core.AlarmHistoryTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ObservationPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DiagnosticTestKt
java -cp "$tmp/core-test.jar" myicsee.core.TuningTestKt
java -cp "$tmp/core-test.jar" myicsee.core.RecordingPatrolTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HomePolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.CardPreviewTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PreviewRefreshTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PreviewModeTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PreviewNetworkGuardTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PlaybackBufferPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveBrowseTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveWorkTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ArchiveUiPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PreviewLayoutPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.CardPreviewLeaseTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HomeOperationGateTestKt
java -cp "$tmp/core-test.jar" myicsee.core.CameraSessionGateTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DvripJsonGuardTestKt
java -cp "$tmp/core-test.jar" myicsee.core.OnvifTransportPolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.VideoEnginePolicyTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcRtpTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcRecoveryTestKt
java -cp "$tmp/core-test.jar" myicsee.core.RtspTransportTestKt
java -cp "$tmp/core-test.jar" myicsee.core.RtspSessionTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcRtspPumpTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcConfigTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcSdpConfigTestKt
java -cp "$tmp/core-test.jar" myicsee.core.G711LiveAudioTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcAudioSessionTestKt
java -cp "$tmp/core-test.jar" myicsee.core.LiveTimingTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcKeepAliveTestKt
java -cp "$tmp/core-test.jar" myicsee.core.LiveResourceTestKt
java -cp "$tmp/core-test.jar" myicsee.core.RtcpObservationTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DiagnosticPlaybackTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DiagnosticSurfaceTestKt
java -cp "$tmp/core-test.jar" myicsee.core.PlaybackAdmissionTestKt
java -cp "$tmp/core-test.jar" myicsee.core.DiagnosticRunBudgetTestKt
java -cp "$tmp/core-test.jar" myicsee.core.ExtendedRenderClockTestKt
java -cp "$tmp/core-test.jar" myicsee.core.HevcExtendedProbeTestKt
java -cp "$tmp/core-test.jar" myicsee.core.AppearanceSettingsTestKt
java -cp "$tmp/core-test.jar" myicsee.core.FrameRetentionTestKt
