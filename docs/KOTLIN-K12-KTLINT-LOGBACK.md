# K12.14 — ktlint isolated logging dependency remediation candidate
Parent 324db808ad8ddf30e7e545a851809b59a96761ad.
Previous scanner CI 49411465911 resolved ktlint 1.5.0 with logback-core 1.3.14 and blocked scanner launch on six OSV matches. Logback 1.3.x is end-of-life; upstream currently lists 1.6.8, JDK 11+ at runtime and SLF4J 2.0.1+. Both core/classic 1.6.8 are listed in Maven Central. Newer Logback releases remove Janino conditional expressions; ktlint 1.5.0 runtime compatibility must be verified, not assumed.
References:
- https://logback.qos.ch/download.html
- https://central.sonatype.com/artifact/ch.qos.logback/logback-core/versions
- https://central.sonatype.com/artifact/ch.qos.logback/logback-classic/versions
- https://github.com/advisories/GHSA-p47f-322f-whfh
- https://github.com/advisories/GHSA-jhq6-gfmj-v8fx
- https://github.com/advisories/GHSA-qqpg-mvqg-649v

Strictly constrain both Logback modules to 1.6.8 only in the isolated ktlint runtimeClasspath. No changes to ktlint version, Detekt configuration, Android runtime, repository policy, OSV gate or scanner exclusions. Do not ignore findings or run autoformat. Normal CI must resolve the complete graph, audit all coordinates and successfully start ktlint; formatting findings may still fail the job. No claim that all advisories are fixed until the actual graph has passed OSV. No local Gradle/Android SDK available. Independent artifact verification remains open.
