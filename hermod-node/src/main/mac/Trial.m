// A made-up source in the place of the camera and the microphone, for a trial build of the helper ('sh build.sh trial', which trial.pl
// then runs). Everything else is the helper as it is: its notice, its ways to end, who comes and how long. macOS is asked for nothing,
// no device is opened and nothing sounds. It writes down what it does in <place>/log. No install carries it.

__attribute__((used)) static const char MADE_UP[] = "HERMOD-MADE-UP-SOURCE"; // by this build.sh knows that it is in a program

static void noted(const char *what) {
    static int o = -1;
    if (o < 0) o = open([place stringByAppendingPathComponent:@"log"].fileSystemRepresentation, O_WRONLY | O_CREAT | O_APPEND | O_NOFOLLOW, 0600);
    dprintf(o, "%.3f %s %u\n", now(), what, lit);
}
static BOOL told(NSString *what) { return !access([place stringByAppendingPathComponent:what].fileSystemRepresentation, F_OK); }

static BOOL atTheScreen(void) { return inFront() && !told(@"elsewhere"); }
static Used used(NSString *sort, AVCaptureDevice *d);
static NSString *status(NSString *sort) { return @"yes"; }
static BOOL mayRecord(void) { return NO; }
static void ask(NSString *sort) { end(@"no"); }

static NSMutableArray<NSPanel *> *notices; // as in Hermod.m, below

// What trial.pl cannot do from outside without a permission of macOS's: a click on the notice, a notice that is gone from a display, and
// a main thread that stands still.
static void tried(void) {
    static dispatch_source_t t[3];
    int by[3] = {SIGUSR1, SIGUSR2, SIGINFO};
    for (int i = 0; i < 3; i++) {
        signal(by[i], SIG_IGN);
        t[i] = dispatch_source_create(DISPATCH_SOURCE_TYPE_SIGNAL, (uintptr_t)by[i], 0, dispatch_get_main_queue());
        dispatch_source_set_event_handler(t[i], ^{
            NSPanel *p = notices.lastObject;
            if (i == 0) [NSApp sendEvent:[NSEvent mouseEventWithType:NSEventTypeLeftMouseDown location:NSMakePoint(NSWidth(p.frame) / 2, NSHeight(p.frame) / 2) modifierFlags:0 timestamp:now() windowNumber:p.windowNumber context:nil eventNumber:1 clickCount:1 pressure:1]];
            if (i == 1) { noted("gone"); [p orderOut:nil]; }
            if (i == 2) { noted("still"); sleep(20); }
        });
        dispatch_resume(t[i]);
    }
}
static BOOL mayLieOver(NSString *program, BOOL locked); // as in Hermod.m, below

// Asked at each look, on the main thread. So here a window is laid over the notice as well, when that is told: one that nobody sees,
// and that takes the click.
static Used used(NSString *sort, AVCaptureDevice *d) {
    static NSPanel *faint;
    NSPanel *p = notices.lastObject;
    if (!faint && p && told(@"faint")) {
        faint = [[NSPanel alloc] initWithContentRect:p.frame styleMask:NSWindowStyleMaskBorderless | NSWindowStyleMaskNonactivatingPanel backing:NSBackingStoreBuffered defer:NO];
        faint.releasedWhenClosed = NO;
        faint.hidesOnDeactivate = NO;
        faint.alphaValue = 0.01;
        faint.level = NSScreenSaverWindowLevel + 1;
        [faint orderFrontRegardless];
        noted("faint");
    }
    return told(@"used") ? SOMEBODY : told(@"unknown") ? NOT_KNOWN : NOBODY;
}

// Of the programs that are Apple's, which may lie over a notice: said for the paths that they have on this very Mac.
static BOOL namesThem(void) {
    NSString *front = nil;
    for (NSDictionary *o in (NSArray *)CFBridgingRelease(CGWindowListCopyWindowInfo(kCGWindowListOptionOnScreenOnly, kCGNullWindowID))) if ([pathOf([o[@"kCGWindowOwnerPID"] intValue]) hasSuffix:@"/WindowServer"]) front = pathOf([o[@"kCGWindowOwnerPID"] intValue]);
    NSString *lock = @"/System/Library/CoreServices/loginwindow.app/Contents/MacOS/loginwindow";
    if (!front || !mayLieOver(front, NO) || !mayLieOver(lock, YES) || mayLieOver(lock, NO)) return NO;
    for (NSString *no in @[@"/System/Library/Frameworks/Ruby.framework/Versions/2.6/usr/bin/ruby", @"/System/Library/CoreServices/Finder.app/Contents/MacOS/Finder", @"/System/Library/CoreServices/ControlCenter.app/Contents/MacOS/ControlCenter", @"/usr/bin/perl", @""]) if (mayLieOver(no, NO) || mayLieOver(no, YES)) return NO;
    return YES;
}

static AVCaptureDevice *meant(NSString *sort, NSString *what, NSString **why) {
    static dispatch_once_t once;
    dispatch_once(&once, ^{ tried(); noted(namesThem() ? "named" : "misnamed"); });
    *why = nil;
    return (AVCaptureDevice *)[NSObject new]; // nobody asks it anything
}

@interface Senses : NSObject
@end
@implementation Senses
- (BOOL)from:(AVCaptureDevice *)d sort:(NSString *)sort to:(int)c {
    Out *out = [[Out alloc] initWith:c];
    Film *film = [sort isEqualToString:@"camera"] ? [[Film alloc] initTo:out] : nil;
    dispatch_queue_t q = dispatch_queue_create("hermod.trial", DISPATCH_QUEUE_SERIAL);
    dispatch_source_t t = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, q);
    CVPixelBufferRef f = NULL;
    if (film) CVPixelBufferCreate(NULL, 1280, 720, kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange, (__bridge CFDictionaryRef)@{(id)kCVPixelBufferIOSurfacePropertiesKey: @{}}, &f);
    __block uint32_t n = 0;
    dispatch_source_set_timer(t, DISPATCH_TIME_NOW, NSEC_PER_SEC / FRAMES, NSEC_PER_MSEC);
    dispatch_source_set_event_handler(t, ^{
        n++;
        if (film) { // a slope that moves, with grain that no encoder makes small
            CVPixelBufferLockBaseAddress(f, 0);
            for (size_t k = 0; k < 2; k++) {
                uint8_t *b = CVPixelBufferGetBaseAddressOfPlane(f, k);
                size_t row = CVPixelBufferGetBytesPerRowOfPlane(f, k), high = CVPixelBufferGetHeightOfPlane(f, k);
                static uint8_t grain[1280];
                for (size_t y = 0; y < high; y++) {
                    arc4random_buf(grain, sizeof grain);
                    for (size_t x = 0; x < 1280; x++) b[y * row + x] = k ? 128 : (uint8_t)(16 + ((x + y + 8 * n) & 127) + (grain[x] & 63));
                }
            }
            CVPixelBufferUnlockBaseAddress(f, 0);
            [film frame:f at:CMClockGetTime(CMClockGetHostTimeClock())];
        } else if (!out.full && mayGo()) { // 440 swings a second, quietly
            NSMutableData *two = [NSMutableData dataWithLength:4 * 48000 / FRAMES];
            int16_t *o = two.mutableBytes;
            for (uint32_t i = 0; i < 48000 / FRAMES; i++) o[2 * i] = o[2 * i + 1] = of((float)(0.1 * sin(2 * M_PI * 440 * (n * (48000 / FRAMES) + i) / 48000)));
            noted("sound");
            [out put:two];
        }
    });
    [out begins];
    dispatch_resume(t);
    [out untilOver];
    dispatch_source_cancel(t);
    dispatch_sync(q, ^{ [film end]; });
    if (f) CVPixelBufferRelease(f);
    return YES;
}
@end
