# Release builds never log: every android.util.Log call is removed.
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
    public static *** println(...);
}
# Notes for compilers that ARCore was built with; nothing at run time.
-dontwarn androidx.annotation.**
