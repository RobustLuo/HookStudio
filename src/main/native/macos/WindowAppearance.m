#import <AppKit/AppKit.h>
#import <dispatch/dispatch.h>
#include <jni.h>

JNIEXPORT void JNICALL
Java_dev_hookstudio_MacWindowAppearance_applyNative(JNIEnv *env, jobject self, jboolean dark) {
    // AppKit runs on its own main thread, not Swing's EDT. Never wait for it from the EDT.
    dispatch_async(dispatch_get_main_queue(), ^{
        @autoreleasepool {
            NSApplication *application = NSApp;
            if (application == nil) return;
            NSAppearanceName name = dark ? NSAppearanceNameDarkAqua : NSAppearanceNameAqua;
            application.appearance = [NSAppearance appearanceNamed:name];
        }
    });
}
