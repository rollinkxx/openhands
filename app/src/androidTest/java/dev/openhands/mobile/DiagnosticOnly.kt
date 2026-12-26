package dev.openhands.mobile

/**
 * Marks tests that talk to the real site and are only run on demand with
 * `am instrument -e class ...`, so the deterministic Gradle suites exclude them through
 * `notAnnotation`.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class DiagnosticOnly
