// Common, fabric and forge each load a Loom of their own, and each copy counts only its own readers of a library jar
// while the JVM holds one open file system per jar. Two remaps at once can therefore close a jar under each other,
// which fails the build with a ClosedFileSystemException.
abstract class RemapLock : BuildService<BuildServiceParameters.None>

val remapLock = gradle.sharedServices.registerIfAbsent("remapLock", RemapLock::class) { maxParallelUsages = 1 }
tasks.named("remapJar") { usesService(remapLock) }
