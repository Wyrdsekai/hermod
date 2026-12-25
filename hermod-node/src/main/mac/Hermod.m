// The helper of Hermod's on a Mac that Apple is asked to allow. macOS lets a program use the camera, the microphone or a recording of
// the screen only where the person at the Mac allowed that one program; so this is one, and it is as small as it can be.
//
//   Hermod devices          the cameras and the microphones of this Mac, a line for each. Uses none of them
//   Hermod allowed <place>  what macOS allows it now. Asks nobody
//   Hermod ask <place>      has macOS ask the person at the screen, and says what they said
//   Hermod lend <place>     a loan: what the one device gives, to whoever comes to <place>/in, one at a time. Only in a place that
//                           root made for a loan
//   Hermod once <place>     the same for one who comes, and then it ends: to try it by hand
//   Hermod send <place>     what is on this Mac's own screen, or what plays on it, to one who comes
//
// What is meant stands in <place>/what, because every account of the Mac sees with what words a program was started:
//   ask    camera|microphone|screen
//   lend   camera|microphone <what it is> <until when, in seconds since 1970>
//   once   camera|microphone <what it is, or -> <for how many seconds>
//   send   screen|sound <display>
//
// launchd starts it, in the session of the person at the screen, and nothing stands between the two: macOS asks for the program that
// launchd started, and would otherwise ask for the one between. What it has to say is one line of fixed words in <place>/said, and why
// it ended in the middle in <place>/ended.
//
// It reads nothing of whoever comes, opens no file but its own in <place>, and has no way to a network. It handles no signal:
// told to end, it ends as the system ends a program, and then nothing holds the device. root does not run it.
#import <AVFoundation/AVFoundation.h>
#import <Cocoa/Cocoa.h>
#import <CommonCrypto/CommonDigest.h>
#import <CoreAudio/CoreAudio.h>
#import <CoreMediaIO/CMIOHardware.h>
#import <ScreenCaptureKit/ScreenCaptureKit.h>
#import <VideoToolbox/VideoToolbox.h>
#include <fcntl.h>
#include <libproc.h>
#include <stdatomic.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>

#ifndef HERMOD_SEATS // where root makes the places of loans, and nobody else can make one
#define HERMOD_SEATS "/var/lib/hermod-seats"
static const uid_t ROOT = 0;
static const int COMES_WITHIN = 60;          // seconds, for whoever is to come where somebody tries it by hand or sends their screen
#else // a trial build, which plays root too
#define ROOT getuid()
static const int COMES_WITHIN = 5;
#endif
static const int LONGEST = 43800;            // seconds: a little more than the longest loan, should nobody be there who ends it
static const int BY_HAND = 300;              // seconds that a trial by hand lasts at most, whatever the script that began it says
static const int FRAMES = 25;                // of a picture, in a second
static const size_t WAITING = 4 << 20;       // so many bytes wait for a slow way at most; what is seen or heard meanwhile is left out
static NSString *place;

static void put(NSString *line, NSString *name) { // whole or not at all
    const char *f = [place stringByAppendingPathComponent:name].fileSystemRepresentation, *n = [place stringByAppendingFormat:@"/%@.new", name].fileSystemRepresentation;
    int o = open(n, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0600);
    if (o < 0) return; // the place is root's by now, or gone: then nobody reads it
    const char *b = [line stringByAppendingString:@"\n"].UTF8String;
    BOOL whole = write(o, b, strlen(b)) == (ssize_t)strlen(b);
    close(o);
    if (whole) rename(n, f);
}
static void say(NSString *line) { // the first that is said counts
    static atomic_flag said = ATOMIC_FLAG_INIT;
    if (!atomic_flag_test_and_set(&said)) put(line, @"said");
}
static _Noreturn void end(NSString *why) { if (why) say(why); _exit(why ? 1 : 0); }
static _Noreturn void over(NSString *why) { put(why, @"ended"); end(why); } // in the middle: whoever began it says so

// The words in the place. A loan's are root's, and a program of this account can neither write them nor have others read in their stead:
// what was opened is looked at, and not what bears that name.
static NSArray<NSString *> *what(uid_t whose) {
    struct stat st;
    int i = open([place stringByAppendingPathComponent:@"what"].fileSystemRepresentation, O_RDONLY | O_NOFOLLOW | O_NONBLOCK);
    char b[256];
    ssize_t n = i < 0 || fstat(i, &st) || !S_ISREG(st.st_mode) || st.st_nlink != 1 || st.st_uid != whose ? 0 : read(i, b, sizeof b);
    if (i >= 0) close(i);
    NSString *all = n > 1 && n < (ssize_t)sizeof b && b[n - 1] == '\n' ? [[NSString alloc] initWithBytes:b length:(NSUInteger)n - 1 encoding:NSASCIIStringEncoding] : nil;
    return all ? [all componentsSeparatedByString:@" "] : @[];
}

// Two clocks that nobody can set back. The first stands still while the Mac sleeps, and is for how long ago something was done; the
// second does not, and is for when something has to be over.
static NSTimeInterval now(void) { return NSProcessInfo.processInfo.systemUptime; }
static NSTimeInterval steady(void) { return clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / 1e9; }

#ifdef HERMOD_TRIAL
static void noted(const char *what);         // what a trial build writes down of itself (Trial.m); nothing in the real one
#else
#define noted(what) ((void)0)
#endif

// Whether the session that this runs in is the one that the screen shows now. A locked screen is still its person's.
static BOOL inFront(void) {
    NSDictionary *s = CFBridgingRelease(CGSessionCopyCurrentDictionary());
    return [s[(__bridge NSString *)kCGSessionOnConsoleKey] boolValue] && [s[(__bridge NSString *)kCGSessionLoginDoneKey] boolValue];
}

#ifndef HERMOD_TRIAL
static BOOL atTheScreen(void) { return inFront(); }
#else // what the made-up source says in the place of macOS: Trial.m
static BOOL atTheScreen(void);
static AVCaptureDevice *meant(NSString *sort, NSString *what, NSString **why);
static NSString *status(NSString *sort);
static BOOL mayRecord(void);
static void ask(NSString *sort);
#endif

// ── whether it may go on ──
//
// The main thread looks twice a second: whether this person is at the screen, whether the notice is seen on every display, whether
// another program began to use the device. Nothing goes out but shortly after a look that found all in order; and where nobody looks
// any more, because that thread stands still, this ends.

static _Atomic(double) good;                 // when all was found in order last; 0 where it was not
static _Atomic(double) looked;               // when somebody looked last
static atomic_uint lit;                      // how many displays had the notice then
static atomic_bool guarded;                  // a camera or a microphone, and not somebody's own screen

static uint32_t displays(void) { uint32_t n = 0; return CGGetActiveDisplayList(0, NULL, &n) ? 0 : n; }

static BOOL mayGo(void) { return !guarded || (now() - good < 1.2 && displays() == lit); } // a display that was just plugged in has no notice yet

static _Atomic(double) ends;                 // when it is over, by the steady clock; 0 where nothing is set
static BOOL isOver(void) { return ends && steady() >= ends; }

static void endsWhereNobodyLooks(void) {
    static dispatch_source_t t;
    looked = now();
    t = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, DISPATCH_TIMER_STRICT, dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0));
    dispatch_source_set_timer(t, DISPATCH_TIME_NOW, NSEC_PER_SEC / 2, NSEC_PER_SEC / 20);
    dispatch_source_set_event_handler(t, ^{ if (now() - looked > 3) end(@"failed"); if (isOver()) end(nil); });
    dispatch_resume(t);
}

// ── which device ──

static AVMediaType media(NSString *sort) { return [sort isEqualToString:@"camera"] ? AVMediaTypeVideo : AVMediaTypeAudio; }

static NSArray<AVCaptureDevice *> *all(NSString *sort) {
    NSArray *types;
    if (@available(macOS 14.0, *)) types = [sort isEqualToString:@"camera"] ? @[AVCaptureDeviceTypeBuiltInWideAngleCamera, AVCaptureDeviceTypeExternal, AVCaptureDeviceTypeContinuityCamera] : @[AVCaptureDeviceTypeMicrophone];
    else {
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
        types = [sort isEqualToString:@"camera"] ? @[AVCaptureDeviceTypeBuiltInWideAngleCamera, AVCaptureDeviceTypeExternalUnknown] : @[AVCaptureDeviceTypeBuiltInMicrophone, AVCaptureDeviceTypeExternalUnknown];
#pragma clang diagnostic pop
    }
    NSArray *found = [AVCaptureDeviceDiscoverySession discoverySessionWithDeviceTypes:types mediaType:media(sort) position:AVCaptureDevicePositionUnspecified].devices;
    return [found filteredArrayUsingPredicate:[NSPredicate predicateWithBlock:^BOOL(AVCaptureDevice *d, NSDictionary *b) { return d.connected && !d.suspended; }]]; // a closed lid suspends the camera in it
}

static NSString *kind(AVCaptureDevice *d) {
    if (d.continuityCamera) return @"phone";
    switch ((UInt32)d.transportType) {
        case kAudioDeviceTransportTypeBuiltIn: return @"built-in";
        case kAudioDeviceTransportTypeUSB: return @"usb";
        case kAudioDeviceTransportTypeBluetooth: case kAudioDeviceTransportTypeBluetoothLE: return @"bluetooth";
        case kAudioDeviceTransportTypeContinuityCaptureWired: case kAudioDeviceTransportTypeContinuityCaptureWireless: return @"phone";
        case kAudioDeviceTransportTypeVirtual: case kAudioDeviceTransportTypeAggregate: case kAudioDeviceTransportTypeAutoAggregate: return @"program"; // made by a program here
    }
    return @"other";
}

static NSString *sum(AVCaptureDevice *d) { // of the name that macOS knows it by, which stays the same, and can say whose phone it is
    NSData *b = [d.uniqueID dataUsingEncoding:NSUTF8StringEncoding];
    unsigned char s[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(b.bytes, (CC_LONG)b.length, s);
    NSMutableString *out = [NSMutableString string];
    for (int i = 0; i < 16; i++) [out appendFormat:@"%02x", s[i]];
    return out;
}

static NSString *which(AVCaptureDevice *d) { // what it is, in the form in which Hermod writes down a camera on every system
    NSString *model = d.modelID ?: @"", *ids = @"-"; // of a USB camera: UVC Camera VendorID_1133 ProductID_2085
    NSTextCheckingResult *r = [[NSRegularExpression regularExpressionWithPattern:@"VendorID_([0-9]{1,5}) ProductID_([0-9]{1,5})\\b" options:0 error:nil] firstMatchInString:model options:0 range:NSMakeRange(0, model.length)];
    if (r) ids = [NSString stringWithFormat:@"%04x:%04x", [model substringWithRange:[r rangeAtIndex:1]].intValue & 0xffff, [model substringWithRange:[r rangeAtIndex:2]].intValue & 0xffff];
    return [NSString stringWithFormat:@"%@/%@/%@/0", kind(d), ids, sum(d)];
}

#ifndef HERMOD_TRIAL
static AVCaptureDevice *meant(NSString *sort, NSString *what, NSString **why) {
    NSMutableArray *fit = [NSMutableArray array];
    for (AVCaptureDevice *d in all(sort)) if ([what isEqualToString:@"-"] ? ![@[@"phone", @"program"] containsObject:kind(d)] : [which(d) isEqualToString:what]) [fit addObject:d];
    *why = fit.count == 0 ? @"absent" : fit.count > 1 && ![what isEqualToString:@"-"] ? @"two" : nil;
    return *why ? nil : fit[0];
}
#endif

static NSString *pathOf(pid_t p) {
    char b[PROC_PIDPATHINFO_MAXSIZE];
    return proc_pidpath(p, b, sizeof b) > 0 ? @(b) : @"";
}

typedef enum { NOBODY, SOMEBODY, NOT_KNOWN } Used; // that macOS answered with an error is not that nobody does

static int64_t audio(AudioObjectID o, AudioObjectPropertySelector what, AudioObjectPropertyScope scope, void *into, uint32_t room, OSStatus *why) { // how many bytes came; or -1
    AudioObjectPropertyAddress a = {what, scope, kAudioObjectPropertyElementMain};
    UInt32 n = room;
    *why = AudioObjectGetPropertyData(o, &a, 0, NULL, &n, into);
    return *why ? -1 : n;
}

// Whether another program uses this microphone. Which programs do, macOS says from 14.2 on; before that only whether any does, and so
// only while this one does not. What listens for "Hey Siri" is none: it is macOS's own, and always there.
static __attribute__((unused)) Used microphoneUsed(AVCaptureDevice *d, BOOL ours) {
    CFStringRef uid = (__bridge CFStringRef)d.uniqueID;
    AudioObjectPropertyAddress a = {kAudioHardwarePropertyTranslateUIDToDevice, kAudioObjectPropertyScopeGlobal, kAudioObjectPropertyElementMain};
    AudioObjectID it = 0;
    UInt32 n = sizeof it, on = 0;
    OSStatus why = 0;
    if (AudioObjectGetPropertyData(kAudioObjectSystemObject, &a, sizeof uid, &uid, &n, &it) || !it) return NOT_KNOWN;
    if (@available(macOS 14.2, *)) {
        AudioObjectID who[4096], uses[256];
        int64_t many = audio(kAudioObjectSystemObject, kAudioHardwarePropertyProcessObjectList, kAudioObjectPropertyScopeGlobal, who, sizeof who, &why);
        if (many <= 0 || many == sizeof who) return NOT_KNOWN; // this one is always among them
        for (int64_t i = 0; i < many / (int64_t)sizeof who[0]; i++) {
            pid_t p = 0;
            on = 0;
            if (audio(who[i], kAudioProcessPropertyPID, kAudioObjectPropertyScopeGlobal, &p, sizeof p, &why) < 0 || (p != getpid() && audio(who[i], kAudioProcessPropertyIsRunningInput, kAudioObjectPropertyScopeGlobal, &on, sizeof on, &why) < 0)) {
                if (why == kAudioHardwareBadObjectError) continue; // it has ended since
                return NOT_KNOWN;
            }
            if (p == getpid() || !on || [pathOf(p) isEqualToString:@"/System/Library/PrivateFrameworks/CoreSpeech.framework/corespeechd"]) continue;
            int64_t have = audio(who[i], kAudioProcessPropertyDevices, kAudioObjectPropertyScopeInput, uses, sizeof uses, &why);
            if (have < 0 && why == kAudioHardwareBadObjectError) continue;
            if (have < 0 || have == sizeof uses) return NOT_KNOWN;
            for (int64_t k = 0; k < have / (int64_t)sizeof uses[0]; k++) if (uses[k] == it) return SOMEBODY;
        }
        return NOBODY;
    }
    if (ours) return NOBODY; // that is all that this macOS says
    return audio(it, kAudioDevicePropertyDeviceIsRunningSomewhere, kAudioObjectPropertyScopeGlobal, &on, sizeof on, &why) < 0 ? NOT_KNOWN : on ? SOMEBODY : NOBODY;
}

// And this camera. Whether any program does, the system says, which counts only while this one does not; while it does, what
// AVCaptureDevice says of others is all that there is; and that is nothing, where both share it: tried on macOS 27, a loan and a video
// call went on side by side. That is known and left so: the notice tells the person, and a click on it ends the loan.
static __attribute__((unused)) Used cameraUsed(AVCaptureDevice *d, BOOL ours) {
    if (d.inUseByAnotherApplication) return SOMEBODY;
    if (ours) return NOBODY;
    CMIOObjectPropertyAddress a = {kCMIOHardwarePropertyDevices, kCMIOObjectPropertyScopeGlobal, kCMIOObjectPropertyElementMain};
    CMIOObjectID all_[256];
    UInt32 n = 0;
    if (CMIOObjectGetPropertyData(kCMIOObjectSystemObject, &a, 0, NULL, sizeof all_, &n, all_)) return NOT_KNOWN;
    for (UInt32 i = 0; i < n / sizeof all_[0]; i++) {
        CFStringRef uid = NULL;
        UInt32 m = 0, on = 0;
        a.mSelector = kCMIODevicePropertyDeviceUID;
        if (CMIOObjectGetPropertyData(all_[i], &a, 0, NULL, sizeof uid, &m, &uid) || !uid) continue; // if it was this one, it is not found below
        if (![CFBridgingRelease(uid) isEqualToString:d.uniqueID]) continue;
        a.mSelector = kCMIODevicePropertyDeviceIsRunningSomewhere;
        return CMIOObjectGetPropertyData(all_[i], &a, 0, NULL, sizeof on, &m, &on) ? NOT_KNOWN : on ? SOMEBODY : NOBODY;
    }
    return NOT_KNOWN;
}

#ifdef HERMOD_TRIAL
static Used used(NSString *sort, AVCaptureDevice *d);
#endif
static atomic_bool ours;                     // whether this uses the device now, or did a moment ago: it takes macOS that long to say otherwise
#ifndef HERMOD_TRIAL
static Used used(NSString *sort, AVCaptureDevice *d) { return [sort isEqualToString:@"camera"] ? cameraUsed(d, ours) : microphoneUsed(d, ours); }
#endif
static NSString *byWhom(Used u) { return u == SOMEBODY ? @"in-use" : @"not-known"; }

static void devices(void) {
    for (NSString *sort in @[@"camera", @"microphone"]) for (AVCaptureDevice *d in all(sort)) {
        NSString *name = [kind(d) isEqualToString:@"phone"] ? @"of a phone near this Mac" // it is called after a person
            : [[d.localizedName componentsSeparatedByCharactersInSet:NSCharacterSet.controlCharacterSet] componentsJoinedByString:@" "];
        printf("%s=%s-%s %s %s\n", sort.UTF8String, kind(d).UTF8String, [sum(d) substringToIndex:6].UTF8String, which(d).UTF8String, name.UTF8String);
    }
}

// ── what macOS allows ──

#ifndef HERMOD_TRIAL
static NSString *status(NSString *sort) {
    switch ([AVCaptureDevice authorizationStatusForMediaType:media(sort)]) {
        case AVAuthorizationStatusAuthorized: return @"yes";
        case AVAuthorizationStatusNotDetermined: return @"unasked";
        default: return @"no";
    }
}
static BOOL mayRecord(void) { return CGPreflightScreenCaptureAccess(); }

static void ask(NSString *sort) {
    if ([sort isEqualToString:@"screen"]) end(CGRequestScreenCaptureAccess() ? @"yes" : @"no"); // it comes back at once; whether it was allowed since, a new start says
    [AVCaptureDevice requestAccessForMediaType:media(sort) completionHandler:^(BOOL yes) { end(yes ? @"yes" : @"no"); }];
    dispatch_main();
}
#endif

// ── the way out ──

@interface Out : NSObject
- (instancetype)initWith:(int)c;
- (BOOL)full;
- (void)put:(NSData *)some;
- (void)begins;
- (void)untilOver;
@end
@implementation Out {
    int c;
    dispatch_queue_t q;
    dispatch_semaphore_t over;
    atomic_size_t waiting;
    atomic_bool gone;
    _Atomic(double) last;
}
- (instancetype)initWith:(int)to {
    self = [super init];
    c = to;
    q = dispatch_queue_create("hermod.out", DISPATCH_QUEUE_SERIAL);
    over = dispatch_semaphore_create(0);
    last = now();
    return self;
}
- (BOOL)full { return atomic_load(&waiting) > WAITING; }
- (void)begins { last = now(); } // the device is at work from now on: some take their time for that
- (void)put:(NSData *)some {
    last = now();
    atomic_fetch_add(&waiting, some.length);
    dispatch_async(q, ^{
        const uint8_t *b = some.bytes;
        for (size_t n = some.length; n && !self->gone; ) {
            ssize_t w = write(self->c, b, n);
            if (w < 0 && errno == EINTR) continue;
            if (w <= 0) { self->gone = true; dispatch_semaphore_signal(self->over); break; }
            b += w;
            n -= (size_t)w;
        }
        atomic_fetch_sub(&self->waiting, some.length);
    });
}
- (void)untilOver { // whoever came has gone, or takes nothing any more; or the device has given nothing for ten seconds
    while (dispatch_semaphore_wait(over, dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC)) && now() - last < 10) { }
    gone = true;
    dispatch_sync(q, ^{ });
    close(c);
}
@end

// ── a picture, as an MPEG transport stream with H.264 ──

static uint32_t check(const uint8_t *p, size_t n) {
    uint32_t c = 0xffffffff;
    while (n--) { c ^= (uint32_t)*p++ << 24; for (int i = 0; i < 8; i++) c = c & 0x80000000 ? c << 1 ^ 0x04c11db7 : c << 1; }
    return c;
}

// Some bytes of one kind, in packets of 188. The first can carry the clock.
static void packets(NSMutableData *out, uint16_t pid, uint8_t *count, const uint8_t *p, size_t n, int64_t clock, BOOL key) {
    for (BOOL first = YES; first || n; first = NO) {
        uint8_t t[188];
        BOOL clocked = first && clock >= 0;
        size_t field = clocked ? 8 : 0;
        if (n < 184 - field) field = 184 - n;
        t[0] = 0x47; t[1] = (uint8_t)((first ? 0x40 : 0) | pid >> 8); t[2] = (uint8_t)pid; t[3] = (uint8_t)((field ? 0x30 : 0x10) | ((*count)++ & 15));
        if (field) t[4] = (uint8_t)(field - 1);
        if (field > 1) { memset(t + 5, 0xff, field - 1); t[5] = clocked ? (key ? 0x50 : 0x10) : 0; }
        if (clocked) { t[6] = (uint8_t)(clock >> 25); t[7] = (uint8_t)(clock >> 17); t[8] = (uint8_t)(clock >> 9); t[9] = (uint8_t)(clock >> 1); t[10] = (uint8_t)(clock << 7 | 0x7e); t[11] = 0; }
        memcpy(t + 4 + field, p, 184 - field);
        p += 184 - field;
        n -= 184 - field;
        [out appendBytes:t length:sizeof t];
    }
}

static void table(NSMutableData *out, uint16_t pid, uint8_t *count, const uint8_t *section, size_t n) {
    uint8_t t[184];
    memset(t, 0xff, sizeof t);
    t[0] = 0;
    memcpy(t + 1, section, n);
    uint32_t c = check(section, n);
    for (int i = 0; i < 4; i++) t[1 + n + (size_t)i] = (uint8_t)(c >> (24 - 8 * i));
    packets(out, pid, count, t, sizeof t, -1, NO);
}

@interface Film : NSObject
- (instancetype)initTo:(Out *)o;
- (void)frame:(CVPixelBufferRef)f at:(CMTime)when;
- (void)end;
@end
@implementation Film {
    Out *out;
    VTCompressionSessionRef coder;
    size_t w, h;
    CMTime began;
    uint8_t n0, n1, n2; // of packets, for each kind
}
- (instancetype)initTo:(Out *)o { self = [super init]; out = o; began = kCMTimeInvalid; return self; }
- (void)frame:(CVPixelBufferRef)f at:(CMTime)when { // always from one queue
    if (out.full || !mayGo()) return; // before it is coded: what is left out here leaves no hole in the stream
    noted("frame");
    if (!coder || w != CVPixelBufferGetWidth(f) || h != CVPixelBufferGetHeight(f)) {
        [self end];
        w = CVPixelBufferGetWidth(f); h = CVPixelBufferGetHeight(f);
        if (VTCompressionSessionCreate(NULL, (int32_t)w, (int32_t)h, kCMVideoCodecType_H264, NULL, NULL, NULL, NULL, NULL, &coder)) { coder = NULL; return; }
        NSDictionary *how = @{(id)kVTCompressionPropertyKey_RealTime: @YES, (id)kVTCompressionPropertyKey_AllowFrameReordering: @NO, (id)kVTCompressionPropertyKey_ProfileLevel: (id)kVTProfileLevel_H264_Main_AutoLevel,
            (id)kVTCompressionPropertyKey_MaxKeyFrameInterval: @(2 * FRAMES), (id)kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration: @2, (id)kVTCompressionPropertyKey_ExpectedFrameRate: @(FRAMES), (id)kVTCompressionPropertyKey_AverageBitRate: @(w * h * (size_t)FRAMES / 8)};
        for (NSString *k in how) VTSessionSetProperty(coder, (__bridge CFStringRef)k, (__bridge CFTypeRef)how[k]);
    }
    if (!CMTIME_IS_VALID(began)) began = when;
    VTCompressionSessionEncodeFrameWithOutputHandler(coder, f, when, kCMTimeInvalid, NULL, NULL, ^(OSStatus s, VTEncodeInfoFlags flags, CMSampleBufferRef b) { if (!s && b && CMSampleBufferDataIsReady(b)) [self coded:b]; });
}
- (void)coded:(CMSampleBufferRef)b { @synchronized (self) {
    static const uint8_t START[] = {0, 0, 0, 1};
    CFArrayRef about = CMSampleBufferGetSampleAttachmentsArray(b, false);
    BOOL key = !about || !CFArrayGetCount(about) || !CFDictionaryContainsKey(CFArrayGetValueAtIndex(about, 0), kCMSampleAttachmentKey_NotSync);
    int64_t at = (int64_t)(CMTimeGetSeconds(CMTimeSubtract(CMSampleBufferGetPresentationTimeStamp(b), began)) * 90000) + 90000;
    NSMutableData *one = [NSMutableData dataWithBytes:(uint8_t[]){0, 0, 1, 0xe0, 0, 0, 0x80, 0x80, 5, (uint8_t)(0x21 | (at >> 29 & 14)), (uint8_t)(at >> 22), (uint8_t)(at >> 14 | 1), (uint8_t)(at >> 7), (uint8_t)(at << 1 | 1), 0, 0, 0, 1, 9, 0xf0} length:20];
    if (key) {
        CMFormatDescriptionRef f = CMSampleBufferGetFormatDescription(b);
        size_t sets = 0;
        CMVideoFormatDescriptionGetH264ParameterSetAtIndex(f, 0, NULL, NULL, &sets, NULL);
        for (size_t i = 0; i < sets; i++) {
            const uint8_t *p; size_t n;
            if (CMVideoFormatDescriptionGetH264ParameterSetAtIndex(f, i, &p, &n, NULL, NULL)) return;
            [one appendBytes:START length:4];
            [one appendBytes:p length:n];
        }
    }
    CMBlockBufferRef data = CMSampleBufferGetDataBuffer(b);
    size_t length = data ? CMBlockBufferGetDataLength(data) : 0;
    NSMutableData *units = [NSMutableData dataWithLength:length];
    if (!length || CMBlockBufferCopyDataBytes(data, 0, length, units.mutableBytes)) return;
    const uint8_t *u = units.bytes;
    for (size_t i = 0; i + 4 <= length; ) { // each with its length before it, and from here on with a mark
        size_t n = (size_t)u[i] << 24 | (size_t)u[i + 1] << 16 | (size_t)u[i + 2] << 8 | u[i + 3];
        i += 4;
        if (n > length - i) return;
        [one appendBytes:START length:4];
        [one appendBytes:u + i length:n];
        i += n;
    }
    NSMutableData *all = [NSMutableData data];
    if (key) {
        table(all, 0, &n0, (uint8_t[]){0, 0xb0, 13, 0, 1, 0xc1, 0, 0, 0, 1, 0xe1, 0}, 12);
        table(all, 0x100, &n1, (uint8_t[]){2, 0xb0, 18, 0, 1, 0xc1, 0, 0, 0xe1, 1, 0xf0, 0, 0x1b, 0xe1, 1, 0xf0, 0}, 17);
    }
    packets(all, 0x101, &n2, one.bytes, one.length, at - 9000, key);
    [out put:all];
} }
- (void)end { if (coder) { VTCompressionSessionCompleteFrames(coder, kCMTimeInvalid); VTCompressionSessionInvalidate(coder); CFRelease(coder); coder = NULL; } }
@end

// ── sound, 48000 times a second, two channels of 16 bits ──

static int16_t of(float x) { return (int16_t)(x >= 1 ? 32767 : x <= -1 ? -32768 : x * 32767); }

// ── a camera or a microphone ──

#ifndef HERMOD_TRIAL
@interface Senses : NSObject <AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate>
@end
@implementation Senses { Out *out; Film *film; }
- (BOOL)from:(AVCaptureDevice *)d sort:(NSString *)sort to:(int)c { // until whoever came has gone; whether the device could be used
    out = [[Out alloc] initWith:c];
    AVCaptureSession *s = [AVCaptureSession new];
    AVCaptureDeviceInput *in = [AVCaptureDeviceInput deviceInputWithDevice:d error:nil];
    dispatch_queue_t q = dispatch_queue_create("hermod.senses", DISPATCH_QUEUE_SERIAL);
    AVCaptureOutput *o;
    if ([sort isEqualToString:@"camera"]) {
        film = [[Film alloc] initTo:out];
        AVCaptureVideoDataOutput *v = [AVCaptureVideoDataOutput new];
        v.videoSettings = @{(id)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange)};
        v.alwaysDiscardsLateVideoFrames = YES;
        [v setSampleBufferDelegate:self queue:q];
        o = v;
    } else {
        film = nil;
        AVCaptureAudioDataOutput *a = [AVCaptureAudioDataOutput new];
        a.audioSettings = @{AVFormatIDKey: @(kAudioFormatLinearPCM), AVSampleRateKey: @48000, AVNumberOfChannelsKey: @1, AVLinearPCMBitDepthKey: @16, AVLinearPCMIsFloatKey: @NO, AVLinearPCMIsBigEndianKey: @NO, AVLinearPCMIsNonInterleaved: @NO};
        [a setSampleBufferDelegate:self queue:q];
        o = a;
    }
    BOOL can = in && [s canAddInput:in];
    if (can) [s addInput:in];
    // Asked for as on Linux, and no promise: the camera built into a Mac gave 1920x1080 all the same (macOS 27). What comes is sent as it is.
    if (can && film && [s canSetSessionPreset:AVCaptureSessionPreset1280x720]) s.sessionPreset = AVCaptureSessionPreset1280x720;
    can = can && [s canAddOutput:o];
    if (!can) { close(c); return NO; }
    [s addOutput:o];
    [s startRunning];
    [out begins];
    [out untilOver];
    [s stopRunning]; // the light is out from here on
    for (AVCaptureInput *i in s.inputs) [s removeInput:i];
    dispatch_sync(q, ^{ [self->film end]; });
    return YES;
}
- (void)captureOutput:(AVCaptureOutput *)o didOutputSampleBuffer:(CMSampleBufferRef)b fromConnection:(AVCaptureConnection *)from {
    if (film) {
        CVPixelBufferRef f = CMSampleBufferGetImageBuffer(b);
        if (f) [film frame:f at:CMSampleBufferGetPresentationTimeStamp(b)];
        return;
    }
    CMBlockBufferRef data = CMSampleBufferGetDataBuffer(b);
    size_t n = data ? CMBlockBufferGetDataLength(data) / 2 : 0;
    if (!n || out.full || !mayGo()) return;
    NSMutableData *one = [NSMutableData dataWithLength:2 * n], *two = [NSMutableData dataWithLength:4 * n];
    if (CMBlockBufferCopyDataBytes(data, 0, 2 * n, one.mutableBytes)) return;
    const int16_t *m = one.bytes;
    int16_t *t = two.mutableBytes;
    for (size_t i = 0; i < n; i++) t[2 * i] = t[2 * i + 1] = m[i];
    [out put:two];
}
@end
#else
#include "Trial.m"
#endif

// ── this Mac's own screen, and what plays on it ──

@interface Own : NSObject <SCStreamOutput, SCStreamDelegate>
@end
@implementation Own { Out *out; Film *film; CVPixelBufferRef picture; NSTimeInterval heard; }
- (void)send:(BOOL)screen display:(SCDisplay *)d width:(size_t)w height:(size_t)h to:(int)c {
    out = [[Out alloc] initWith:c];
    SCStreamConfiguration *how = [SCStreamConfiguration new];
    how.width = w; how.height = h;
    how.minimumFrameInterval = CMTimeMake(1, screen ? FRAMES : 1);
    how.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange;
    how.showsCursor = YES;
    if (!screen) { how.capturesAudio = YES; how.sampleRate = 48000; how.channelCount = 2; how.excludesCurrentProcessAudio = YES; }
    SCStream *s = [[SCStream alloc] initWithFilter:[[SCContentFilter alloc] initWithDisplay:d excludingWindows:@[]] configuration:how delegate:self];
    dispatch_queue_t q = dispatch_queue_create("hermod.own", DISPATCH_QUEUE_SERIAL);
    // Where only the sound is wanted a picture comes all the same, two dots wide, and is thrown away.
    if (![s addStreamOutput:self type:SCStreamOutputTypeScreen sampleHandlerQueue:q error:nil] || (!screen && ![s addStreamOutput:self type:SCStreamOutputTypeAudio sampleHandlerQueue:q error:nil])) end(@"failed");
    [s startCaptureWithCompletionHandler:^(NSError *e) { if (e) end(@"failed"); }];
    // macOS gives a picture only when something on the screen has changed, and whoever comes gets them evenly; and where it gives no
    // sound because nothing plays, they get silence, and are not taken for forgotten.
    dispatch_source_t t = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, q);
    if (screen) film = [[Film alloc] initTo:out];
    heard = now();
    dispatch_source_set_timer(t, DISPATCH_TIME_NOW, screen ? NSEC_PER_SEC / FRAMES : NSEC_PER_SEC / 10, NSEC_PER_MSEC);
    dispatch_source_set_event_handler(t, ^{
        if (screen) { if (self->picture) [self->film frame:self->picture at:CMClockGetTime(CMClockGetHostTimeClock())]; }
        else if (now() - self->heard > 0.3) [self->out put:[NSMutableData dataWithLength:4 * 4800]];
    });
    dispatch_resume(t);
    [out untilOver];
    dispatch_source_cancel(t);
}
- (void)stream:(SCStream *)s didOutputSampleBuffer:(CMSampleBufferRef)b ofType:(SCStreamOutputType)type {
    if (type == SCStreamOutputTypeScreen) {
        CVPixelBufferRef f = CMSampleBufferGetImageBuffer(b);
        if (!film || !f) return;
        CVPixelBufferRetain(f);
        if (picture) CVPixelBufferRelease(picture);
        picture = f;
        return;
    }
    if (out.full) return;
    const AudioStreamBasicDescription *is = CMAudioFormatDescriptionGetStreamBasicDescription(CMSampleBufferGetFormatDescription(b));
    size_t n = (size_t)CMSampleBufferGetNumSamples(b), need = 0;
    if (!n || !is || !(is->mFormatFlags & kAudioFormatFlagIsFloat) || is->mBitsPerChannel != 32 || is->mChannelsPerFrame != 2) return;
    CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(b, &need, NULL, 0, NULL, NULL, 0, NULL);
    NSMutableData *room = [NSMutableData dataWithLength:need];
    AudioBufferList *l = room.mutableBytes;
    CMBlockBufferRef held = NULL;
    if (CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(b, NULL, l, need, NULL, NULL, 0, &held)) return;
    BOOL apart = (is->mFormatFlags & kAudioFormatFlagIsNonInterleaved) != 0;
    if (l->mNumberBuffers == (apart ? 2 : 1) && l->mBuffers[0].mDataByteSize >= (apart ? 4 : 8) * n) {
        const float *x = l->mBuffers[0].mData, *y = apart ? l->mBuffers[1].mData : x + 1;
        size_t step = apart ? 1 : 2;
        NSMutableData *two = [NSMutableData dataWithLength:4 * n];
        int16_t *o = two.mutableBytes;
        for (size_t i = 0; i < n; i++) { o[2 * i] = of(x[i * step]); o[2 * i + 1] = of(y[i * step]); }
        [out put:two];
        heard = now();
    }
    CFRelease(held);
}
- (void)stream:(SCStream *)s didStopWithError:(NSError *)e { over(@"stopped"); } // the person ended it in the menu of the Mac
@end

// ── the notice ──

static int there = -1;                       // the file that is held for as long as this runs

static _Noreturn void clicked(void) { // whoever is at the Mac comes first. The service reads it, and lends nothing of this for a minute
    if (there >= 0) (void)!pwrite(there, "clicked\n", 8, 0);
    over(@"clicked");
}

@interface Notice : NSView
@end
@implementation Notice
- (BOOL)acceptsFirstMouse:(NSEvent *)e { return YES; }
- (NSView *)hitTest:(NSPoint)p { return [super hitTest:p] ? self : nil; } // the words are part of it
- (void)mouseDown:(NSEvent *)e { clicked(); }
- (void)rightMouseDown:(NSEvent *)e { clicked(); }
@end

static NSMutableArray<NSPanel *> *notices;

// On every screen of the Mac, over everything else, for as long as this runs. Each has a place of its own, so that none lies on another:
// a camera's, below it a microphone's, and below those what is tried by hand.
static void notice(NSString *sort, BOOL byHand) {
    for (NSPanel *p in notices) [p orderOut:nil];
    notices = [NSMutableArray array];
    NSString *words = [NSString stringWithFormat:byHand ? @"A %@ of this Mac is being tried by hand, and that ends by itself in a moment. To end it now: click here"
        : @"A %@ of this machine is being used through Hermod. To end it: click here. To keep it off: hermod mine", sort];
    int place_ = ([sort isEqualToString:@"camera"] ? 0 : 1) + (byHand ? 2 : 0);
    for (NSScreen *s in NSScreen.screens) {
        NSTextField *t = [NSTextField labelWithString:words];
        t.font = [NSFont systemFontOfSize:13 weight:NSFontWeightMedium];
        [t sizeToFit];
        NSSize z = t.frame.size;
        NSRect in = s.visibleFrame;
        NSPanel *p = [[NSPanel alloc] initWithContentRect:NSMakeRect(NSMaxX(in) - z.width - 40, NSMaxY(in) - (place_ + 1) * (z.height + 32), z.width + 28, z.height + 20) styleMask:NSWindowStyleMaskBorderless | NSWindowStyleMaskNonactivatingPanel backing:NSBackingStoreBuffered defer:NO];
        p.releasedWhenClosed = NO;
        p.hidesOnDeactivate = NO;
        p.level = NSScreenSaverWindowLevel;
        p.collectionBehavior = NSWindowCollectionBehaviorCanJoinAllSpaces | NSWindowCollectionBehaviorFullScreenAuxiliary | NSWindowCollectionBehaviorStationary;
        p.movable = NO;
        p.backgroundColor = NSColor.windowBackgroundColor;
        p.contentView = [Notice new];
        [t setFrameOrigin:NSMakePoint(14, 10)];
        [p.contentView addSubview:t];
        [p orderFrontRegardless];
        [notices addObject:p];
    }
}

static BOOL isLocked(void) {
    NSDictionary *s = CFBridgingRelease(CGSessionCopyCurrentDictionary());
    return [s[@"CGSSessionScreenIsLocked"] boolValue];
}

// Which programs may lie over a notice, by name and not by the folder that they are in: Apple's folders hold some that run what others
// wrote. What draws the screen, always: the pointer is a window of it. The lock and the screen saver only while the screen is locked.
static BOOL mayLieOver(NSString *program, BOOL locked) {
    if ([@[@"/System/Library/PrivateFrameworks/SkyLight.framework/Versions/A/Resources/WindowServer", @"/System/Library/PrivateFrameworks/SkyLight.framework/Resources/WindowServer"] containsObject:program]) return YES;
    return locked && [@[@"/System/Library/CoreServices/loginwindow.app/Contents/MacOS/loginwindow", @"/System/Library/CoreServices/ScreenSaverEngine.app/Contents/MacOS/ScreenSaverEngine",
        @"/System/Library/Frameworks/ScreenSaver.framework/PlugIns/legacyScreenSaver.appex/Contents/MacOS/legacyScreenSaver", @"/System/Library/Frameworks/ScreenSaver.framework/PlugIns/legacyScreenSaver-x86_64.appex/Contents/MacOS/legacyScreenSaver-x86_64"] containsObject:program];
}

// Whether it is seen on every display, by the word of what draws the screen and not by this program's own; and whether no window lies
// over it, however faint: a faint one can take the click, and many of them hide it.
static BOOL shown(BOOL *covered) {
    *covered = NO;
    CGDirectDisplayID d[32];
    uint32_t n = 0, seen = 0;
    BOOL locked = isLocked();
    if (CGGetActiveDisplayList(32, d, &n) || !n || n != notices.count) return NO;
    for (NSPanel *p in notices) {
        CGWindowID w = (CGWindowID)p.windowNumber;
        NSDictionary *is = [(NSArray *)CFBridgingRelease(CGWindowListCopyWindowInfo(kCGWindowListOptionIncludingWindow, w)) firstObject];
        CGRect at;
        if (![is[(__bridge NSString *)kCGWindowIsOnscreen] boolValue] || !CGRectMakeWithDictionaryRepresentation((__bridge CFDictionaryRef)is[(__bridge NSString *)kCGWindowBounds], &at)) return NO;
        for (uint32_t i = 0; i < n; i++) if (CGRectContainsRect(CGDisplayBounds(d[i]), at)) { seen++; d[i] = d[--n]; break; }
        for (NSDictionary *o in (NSArray *)CFBridgingRelease(CGWindowListCopyWindowInfo(kCGWindowListOptionOnScreenAboveWindow, w))) {
            CGRect over_;
            if (CGRectMakeWithDictionaryRepresentation((__bridge CFDictionaryRef)o[(__bridge NSString *)kCGWindowBounds], &over_) && !CGRectIntersectsRect(at, over_)) continue;
            if (mayLieOver(pathOf([o[(__bridge NSString *)kCGWindowOwnerPID] intValue]), locked)) continue;
            *covered = YES;
            return NO;
        }
    }
    return seen == notices.count;
}

// ── where whoever comes, comes ──

static int waits(void) {
    // First what says that this runs: held for as long as it does, and let go by the system when it ends, however it ends.
    int l = there = open([place stringByAppendingPathComponent:@"there"].fileSystemRepresentation, O_RDWR | O_CREAT | O_EXCL | O_NOFOLLOW, 0640);
    struct flock all = {.l_type = F_WRLCK, .l_whence = SEEK_SET};
    if (l < 0 || fchmod(l, 0640) || fcntl(l, F_SETLK, &all)) end(@"failed");
    struct sockaddr_un at = {.sun_family = AF_UNIX};
    const char *in = [place stringByAppendingPathComponent:@"in"].fileSystemRepresentation;
    int s = socket(AF_UNIX, SOCK_STREAM, 0);
    if (s < 0 || strlen(in) >= sizeof at.sun_path) end(@"failed");
    strlcpy(at.sun_path, in, sizeof at.sun_path);
    if (bind(s, (struct sockaddr *)&at, sizeof at) || listen(s, 1) || chmod(in, 0660)) end(@"failed"); // the rights are the last
    return s;
}

static int comes(int s) {
    int c;
    while ((c = accept(s, NULL, NULL)) < 0) if (errno != EINTR && errno != ECONNABORTED) end(@"failed");
    setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &(struct timeval){.tv_sec = 10}, sizeof(struct timeval));
    return c;
}

// Only root can make a place there, so what is lent there is a loan that the service knows, and 'hermod mine' ends it.
static BOOL isALoans(void) {
    struct stat st;
    NSString *seats = @HERMOD_SEATS;
    return [place.stringByDeletingLastPathComponent isEqualToString:seats] && [place.lastPathComponent rangeOfString:@"^[A-Za-z0-9]{20}$" options:NSRegularExpressionSearch].length
        && !lstat(seats.fileSystemRepresentation, &st) && S_ISDIR(st.st_mode) && st.st_uid == ROOT && !(st.st_mode & 022);
}

// <until>: when a loan ends, by the clock, whoever else should have ended it; or, by hand, for how many seconds it is tried.
static void lend(NSString *sort, NSString *what, long until, BOOL once) {
    // Everything that can be refused is, before anything is on the screen.
    if (!atTheScreen()) end(@"elsewhere");
    if (![status(sort) isEqualToString:@"yes"]) end(@"not-allowed");
    NSString *why;
    AVCaptureDevice *it = meant(sort, what, &why);
    if (!it) end(why);
    Used by = used(sort, it);
    if (by) end(byWhom(by));
    long left = once ? COMES_WITHIN : until - time(NULL);
    if (left < 1 || left > LONGEST) end(@"failed");
    ends = steady() + left;
    alarm((unsigned)left); // the same by another way, which needs no thread of this
    guarded = true;
    static __attribute__((unused)) id<NSObject> awake; // macOS would let what is in nobody's sight look more seldom
    awake = [NSProcessInfo.processInfo beginActivityWithOptions:NSActivityUserInitiatedAllowingIdleSystemSleep | NSActivityLatencyCritical reason:@"a notice is looked after"];
    [NSApplication sharedApplication];
    [NSApp setActivationPolicy:NSApplicationActivationPolicyAccessory];
    notice(sort, once);
    [NSNotificationCenter.defaultCenter addObserverForName:NSApplicationDidChangeScreenParametersNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) { notice(sort, once); }];
    [NSWorkspace.sharedWorkspace.notificationCenter addObserverForName:NSWorkspaceSessionDidResignActiveNotification object:nil queue:nil usingBlock:^(NSNotification *n) { over(@"elsewhere"); }]; // at once
    endsWhereNobodyLooks();
    __block int unseen = 0, unknown = 0;
    __block BOOL lent = NO;
    NSTimer *looks = [NSTimer timerWithTimeInterval:0.5 repeats:YES block:^(NSTimer *t) {
        looked = now();
        if (!atTheScreen()) over(@"elsewhere"); // logged out, or another account is in front
        if (isOver()) end(nil);
        Used u = used(sort, it);
        if (u == SOMEBODY || (unknown = u ? unknown + 1 : 0) >= 2) over(byWhom(u));
        if (u) { good = 0; return; }
        uint32_t many = displays();
        BOOL covered;
        if (!shown(&covered)) {
            good = 0; // nothing goes out from here on
            if (++unseen >= 4) over(@"no-notice");
            if (unseen == 2 && !covered) notice(sort, once); // it does not fight with another window for the place
            return;
        }
        unseen = 0;
        lit = many;
        good = now();
        noted("seen");
        if (lent) return;
        lent = YES;
        signal(SIGTERM, SIG_DFL); // whatever else what draws windows here would have made of it
        int s = waits(); // only now can anybody come
        [NSThread detachNewThreadWithBlock:^{
            while (1) @autoreleasepool {
                int c = comes(s);
                if (once) { ends = steady() + until; alarm((unsigned)until); }
                NSString *not = nil;
                AVCaptureDevice *d = [status(sort) isEqualToString:@"yes"] ? meant(sort, what, &not) : nil; // it may have been pulled out since, or be allowed no more
                if (!d) over(@"absent");
                for (int i = 0; i < 30 && ours; i++) usleep(100000); // the last one has just gone
                Used u = used(sort, d);
                if (u) over(byWhom(u));
                ours = true;
                noted("on");
                if (![[Senses new] from:d sort:sort to:c]) over(@"absent");
                noted("off");
                if (once) end(nil);
                dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), dispatch_get_global_queue(QOS_CLASS_DEFAULT, 0), ^{ ours = false; });
            }
        }];
    }];
    [NSRunLoop.mainRunLoop addTimer:looks forMode:NSRunLoopCommonModes];
    [looks fire];
    [NSApp run];
}

static void sendOwn(BOOL screen, int number) {
    if (!atTheScreen()) end(@"elsewhere");
    if (!mayRecord()) end(@"not-allowed");
    [NSApplication sharedApplication];
    [NSApp setActivationPolicy:NSApplicationActivationPolicyProhibited];
    [NSWorkspace.sharedWorkspace.notificationCenter addObserverForName:NSWorkspaceSessionDidResignActiveNotification object:nil queue:nil usingBlock:^(NSNotification *n) { over(@"elsewhere"); }];
    endsWhereNobodyLooks();
    [NSRunLoop.mainRunLoop addTimer:[NSTimer timerWithTimeInterval:0.5 repeats:YES block:^(NSTimer *t) { looked = now(); if (!atTheScreen()) over(@"elsewhere"); }] forMode:NSRunLoopCommonModes];
    [SCShareableContent getShareableContentExcludingDesktopWindows:NO onScreenWindowsOnly:YES completionHandler:^(SCShareableContent *has, NSError *e) {
        // The one with the menu bar is the first, and the others follow from left to right.
        NSArray<SCDisplay *> *d = [has.displays sortedArrayUsingComparator:^NSComparisonResult(SCDisplay *a, SCDisplay *b) {
            CGDirectDisplayID m = CGMainDisplayID();
            if ((a.displayID == m) != (b.displayID == m)) return a.displayID == m ? NSOrderedAscending : NSOrderedDescending;
            return a.frame.origin.x < b.frame.origin.x ? NSOrderedAscending : a.frame.origin.x > b.frame.origin.x ? NSOrderedDescending : NSOrderedSame;
        }];
        if (!d.count) end(@"failed");
        if (number < 1 || (NSUInteger)number > d.count) end([NSString stringWithFormat:@"display 0 %lu 0 0", (unsigned long)d.count]);
        SCDisplay *one = d[(NSUInteger)number - 1];
        CGDisplayModeRef mode = CGDisplayCopyDisplayMode(one.displayID);
        double w = mode ? CGDisplayModeGetPixelWidth(mode) : one.width, h = mode ? CGDisplayModeGetPixelHeight(mode) : one.height;
        if (mode) CGDisplayModeRelease(mode);
        double less = MIN(1, MIN(1920 / w, 1200 / h));
        size_t wide = screen ? (size_t)(w * less) / 2 * 2 : 2, high = screen ? (size_t)(h * less) / 2 * 2 : 2;
        say([NSString stringWithFormat:@"display %d %lu %zu %zu", number, (unsigned long)d.count, wide, high]);
        int s = waits();
        [NSThread detachNewThreadWithBlock:^{
            alarm((unsigned)COMES_WITHIN); // for whoever is to come, and never comes
            int c = comes(s);
            alarm(LONGEST);
            [[Own new] send:screen display:one width:wide height:high to:c];
            end(nil);
        }];
    }];
    [NSApp run];
}

#ifndef HERMOD_PARTS // the parts of it that need no device are tried by another main
int main(int n, const char **w) {
    @autoreleasepool {
        if (!geteuid()) { fprintf(stderr, "hermod: root does not run this: it is for the person at the screen\n"); return 2; }
        signal(SIGPIPE, SIG_IGN);
        signal(SIGALRM, SIG_DFL); // whoever started this can have had it ignored or held back
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, NULL);
        alarm(LONGEST); // the system ends it then, as with any other signal
        NSMutableArray<NSString *> *a = [NSMutableArray array];
        for (int i = 1; i < n; i++) [a addObject:@(w[i]) ?: @""];
        NSString *does = a.count ? a[0] : @"";
        if ([does isEqualToString:@"devices"] && a.count == 1) { devices(); return 0; }
        NSArray *senses = @[@"camera", @"microphone"];
        if (a.count == 2 && [a[1] hasPrefix:@"/"]) {
            place = a[1];
            if ([does isEqualToString:@"allowed"]) end([NSString stringWithFormat:@"camera=%@ microphone=%@ screen=%@", status(@"camera"), status(@"microphone"), mayRecord() ? @"yes" : @"no"]);
            NSArray<NSString *> *m = what([does isEqualToString:@"lend"] || isALoans() ? ROOT : getuid());
            NSString *sort = m.count ? m[0] : @"";
            long number = m.count ? m.lastObject.longLongValue : 0;
            if ([does isEqualToString:@"ask"] && m.count == 1 && ([senses containsObject:sort] || [sort isEqualToString:@"screen"])) ask(sort);
            if ([does isEqualToString:@"lend"] && m.count == 3 && [senses containsObject:sort] && isALoans()) lend(sort, m[1], number, NO);
            if ([does isEqualToString:@"once"] && m.count == 3 && [senses containsObject:sort] && number >= 1 && number <= BY_HAND) lend(sort, m[1], number, YES);
            if ([does isEqualToString:@"send"] && m.count == 2 && ([sort isEqualToString:@"screen"] || [sort isEqualToString:@"sound"])) sendOwn([sort isEqualToString:@"screen"], (int)number);
        }
        fprintf(stderr, "hermod: this is started by Hermod and by nobody else. To try it: sh from-mac.sh, in the folder that it is in\n");
        return 2;
    }
}
#endif
