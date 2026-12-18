package myicsee.core

fun main() {
    check(QualityProfiles.eligible("source-A", "source-A", "main", "H264", FrameSize(1920, 1080)))
    check(QualityProfiles.eligible("source-A", "source-A", "sub", "H264", FrameSize(640, 360)))
    check(QualityProfiles.eligible("source-A", "source-A", "hevc", "H265", FrameSize(3840, 2160)))
    check(!QualityProfiles.eligible("source-A", "source-B", "sub", "H264", FrameSize(640, 360)))
    check(!QualityProfiles.eligible("", "", "sub", "H264", FrameSize(640, 360)))
    check(!QualityProfiles.eligible("source-A", "source-A", "", "H264", FrameSize(640, 360)))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "JPEG", FrameSize(640, 360)))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "H264", FrameSize(0, 360)))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "H264", FrameSize(8193, 360)))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub\n", "H264", FrameSize(640, 360)))
    println("Quality profile checks passed (10)")
}
