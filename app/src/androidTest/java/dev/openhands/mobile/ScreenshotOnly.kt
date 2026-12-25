package dev.openhands.mobile

/**
 * Marks tests that are only run on demand with `am instrument -e class ...`, so the Gradle
 * connected runs exclude them through `notAnnotation`.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class ScreenshotOnly
