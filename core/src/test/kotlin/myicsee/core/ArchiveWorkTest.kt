package myicsee.core
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
fun main(){
    val gate=ArchiveWorkGate()
    val first=checkNotNull(gate.tryAcquire())
    check(gate.tryAcquire()==null)
    first.close()
    val second=checkNotNull(gate.tryAcquire())
    first.close()
    check(gate.tryAcquire()==null)
    second.close()
    checkNotNull(gate.tryAcquire()).close()
    val start=CountDownLatch(1);val done=CountDownLatch(8);val release=CountDownLatch(1);val winners=AtomicInteger()
    repeat(8){Thread{start.await();val lease=gate.tryAcquire();if(lease!=null)winners.incrementAndGet();done.countDown();release.await();lease?.close()}.start()}
    start.countDown();done.await();check(winners.get()==1);release.countDown()
    val dir=Files.createTempDirectory("archive-work-test")
    try{
        val now=200_000_000L
        fun file(name:String,stamp:Long)=Files.createFile(dir.resolve(name)).also{Files.setLastModifiedTime(it,FileTime.fromMillis(stamp))}
        val old=file("myicsee_export_123.mp4",now-ArchiveStaging.MIN_AGE_MS)
        val thumb=file("myicsee_thumb_456.mp4",now-ArchiveStaging.MIN_AGE_MS-1)
        val fresh=file("myicsee_thumb_789.mp4",now-1000)
        val future=file("myicsee_export_333.mp4",now+1000)
        val foreign=file("other.mp4",0)
        val wrong=file("myicsee_export_abc.mp4",0)
        val folder=Files.createDirectory(dir.resolve("myicsee_thumb_999.mp4"))
        check(ArchiveStaging.prune(dir.toFile(),now)==2)
        check(!Files.exists(old));check(!Files.exists(thumb));check(Files.exists(fresh));check(Files.exists(future));check(Files.exists(foreign));check(Files.exists(wrong));check(Files.isDirectory(folder))
        check(ArchiveStaging.prune(dir.toFile(),now)==0)
        val symlink=Files.createSymbolicLink(dir.resolve("myicsee_export_321.mp4"),foreign)
        check(ArchiveStaging.prune(dir.toFile(),now)==0);check(Files.isSymbolicLink(symlink));check(Files.exists(foreign))
    }finally{dir.toFile().deleteRecursively()}
    println("ArchiveWork: all checks passed")
}
