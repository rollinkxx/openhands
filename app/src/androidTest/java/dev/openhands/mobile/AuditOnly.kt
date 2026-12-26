package dev.openhands.mobile

/**
 * Marks the forensic audit suites. They assert the *correct* behaviour of the findings under
 * investigation, so they are expected to fail until the findings are fixed. The regular CI matrix
 * excludes them with `notAnnotation=dev.openhands.mobile.AuditOnly`; the dedicated audit workflow
 * runs only them.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class AuditOnly
