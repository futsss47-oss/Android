package com.example.aiphoneassistant

fun main() {
 val fixture = VoiceScreenWindow("org.example.qa", 14)
 val otherPackage = VoiceScreenWindow("com.android.settings", 18)
 val newWindow = VoiceScreenWindow("org.example.qa", 29)
 val contextual = VoiceScreenGuard(fixture, fixture.packageName)
 check(contextual.allows(fixture))
 check(!contextual.allows(otherPackage))
 check(!contextual.allows(newWindow))
 check(!contextual.allows(null))
 check(!VoiceScreenGuard(null, fixture.packageName).allows(fixture))
 check(!VoiceScreenGuard(fixture, otherPackage.packageName).allows(fixture))
 check(VoiceScreenGuard(fixture, null).allows(fixture))
 check(!VoiceScreenGuard(fixture, null).allows(otherPackage))
 check(!VoiceScreenGuard(fixture, null).allows(newWindow))
 println("Voice screen scope: 9 checks, including package switch, same-package new window and unavailable origin")
}
