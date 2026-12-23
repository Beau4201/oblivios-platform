// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.hosttest

import java.io.File
import java.security.SecureRandom
import org.oblivios.passwords.tripwire.DecoyLogins

fun main() {
    val random = SecureRandom()
    val file = File.createTempFile("decoys", ".tsv").apply { delete(); deleteOnExit() }
    val logins = DecoyLogins(file) { random.nextInt(it) }

    Check.equal("nothing for an app that was not chosen", null, logins.of("com.example.a"))
    val first = logins.make("com.example.a") ?: throw AssertionError("no decoy made")
    Check.that("the address ends in .invalid: ${first.username}", first.username.matches(Regex("[a-z]+\\.[a-z]+@[a-z]+\\.invalid")))
    Check.equal("a password of 16 characters", 16, first.password.length)
    Check.that("printable, no tab or newline", first.password.all { it in '!'..'~' })
    Check.equal("only the chosen app gets it", null, logins.of("com.example.b"))

    val again = DecoyLogins(file) { random.nextInt(it) }
    Check.equal("it survives a restart", first.username to first.password, again.of("com.example.a")?.let { it.username to it.password })

    val second = again.make("com.example.a") ?: throw AssertionError("no decoy made again")
    Check.that("made again on request", second.password != first.password)
    Check.equal("one per app", 1, again.all().size)

    again.make("com.example.b")
    again.remove("com.example.a")
    Check.equal("removed", listOf("com.example.b"), DecoyLogins(file) { random.nextInt(it) }.all().map { it.packageName })

    Check.equal("a name that is no package is refused", null, again.make("com.example\tx"))
    file.appendText("broken line\n\na.b\tu\n")
    Check.equal("a damaged line is skipped", 1, DecoyLogins(file) { random.nextInt(it) }.all().size)

    for (i in 0 until DecoyLogins.MAX_APPS) again.make("com.example.n$i")
    Check.equal("bounded", DecoyLogins.MAX_APPS, again.all().size)
    Check.equal("refused when the list is full", null, again.make("com.example.over"))

    Check.done("DecoyLogins")
}
