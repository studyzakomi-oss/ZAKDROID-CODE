package tech.zakomi.zakdroid.runtime

import java.security.MessageDigest

/**
 * The app's own C file that is linked into every C and C++ program (setting "Show output
 * immediately", on by default). The user's source file is never changed.
 *
 * Why: the toolchain is Alpine Linux with musl libc. On a terminal musl makes stdout line
 * buffered, and unlike glibc and Android's bionic it does not flush stdout when the program
 * reads stdin. A prompt without a newline (`printf("Enter: "); scanf(...)`) therefore stays
 * in the buffer and the program looks frozen while it waits for input.
 *
 * The constructor runs before `main` (and before C++ static initializers, priority 101), so
 * every write to stdout appears at once. C++ `std::cout` writes through C stdio by default
 * (`sync_with_stdio(true)`), and `std::cin` is tied to `std::cout`, which flushes it before
 * each read even when a program turns off stdio syncing.
 */
object UnbufferedStdout {
    val SOURCE = """
        |/* zakdroid-code: show program output at once (musl does not flush stdout before reading stdin). */
        |#include <stdio.h>
        |
        |__attribute__((constructor(101))) static void zd_init(void) {
        |    setvbuf(stdout, NULL, _IONBF, 0);
        |}
        |""".trimMargin()

    /** First 12 hex digits of the source's SHA-256: names the files and enters the build cache key. */
    val VERSION: String = MessageDigest.getInstance("SHA-256").digest(SOURCE.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(12)

    /** Guest path of the C file, written by the app before a build. */
    const val GUEST_DIR = RunScript.GUEST_BUILD_ROOT + "/support"
    val guestSource: String get() = "$GUEST_DIR/zd_unbuffered-$VERSION.c"
    val guestObject: String get() = "$GUEST_DIR/zd_unbuffered-$VERSION.o"

    /** Enters the build cache key, so binaries built without it (or with another version) are rebuilt once. */
    fun cacheTag(target: RunTarget): String =
        if (target.unbufferedStdout && target.language != RunLanguage.Python) "unbuffered-stdout:$VERSION" else "buffered-stdout"
}
