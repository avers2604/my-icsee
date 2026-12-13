package myicsee.core
fun main() {
    check(QualityProfiles.eligible("source-A", "source-A", "main", "H264", 1920, 1080))
    check(QualityProfiles.eligible("source-A", "source-A", "sub", "H264", 640, 360))
    check(QualityProfiles.eligible("source-A", "source-A", "hevc", "H265", 3840, 2160))
    check(!QualityProfiles.eligible("source-A", "source-B", "sub", "H264", 640, 360))
    check(!QualityProfiles.eligible("", "", "sub", "H264", 640, 360))
    check(!QualityProfiles.eligible("source-A", "source-A", "", "H264", 640, 360))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "JPEG", 640, 360))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "H264", 0, 360))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub", "H264", 8193, 360))
    check(!QualityProfiles.eligible("source-A", "source-A", "sub\n", "H264", 640, 360))
    println("Quality profile checks passed (10)")
}
