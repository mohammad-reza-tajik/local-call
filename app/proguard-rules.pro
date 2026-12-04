# The app has no reflection or serialization, so the default optimized rules are enough.
# If a release-only crash ever shows up, add -keep rules for the class named in the stack trace.

# Keep readable stack traces if you upload mapping.txt to a crash reporter.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin inserts null-check calls into functions; they only guard against bugs in mixed Java/Kotlin
# code, and this app is pure Kotlin, so R8 may drop them to save space.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkNotNull(java.lang.Object);
    static void checkNotNull(java.lang.Object, java.lang.String);
    static void checkNotNullParameter(java.lang.Object, java.lang.String);
    static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
}
