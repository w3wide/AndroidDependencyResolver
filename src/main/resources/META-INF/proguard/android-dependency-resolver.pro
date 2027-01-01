# Consumer R8/ProGuard rules for com.w3wide:android-dependency-resolver.
# Note: OkHttp, kotlinx-coroutines, and kotlinx-serialization ship their own consumer rules.

# Preserve SAX LexicalHandler callback used by PomParser via setProperty(".../lexical-handler").
-keepclassmembers class com.w3wide.resolver.metadata.** extends org.xml.sax.ext.DefaultHandler2 {
    public void comment(char[], int, int);
}
