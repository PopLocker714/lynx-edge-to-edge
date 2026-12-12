#import "LEEKeyboardMotionState.h"
#import <Lynx/LynxComponentRegistry.h>
#import <Lynx/LynxEventEmitter.h>
#import <Lynx/LynxPropsProcessor.h>
#import <Lynx/LynxUI.h>
#import <UIKit/UIKit.h>

@interface LEEKeyboardStickyView : LynxUI
- (void)updateAttachment;
- (void)wakeSampler;
- (void)sampleKeyboard;
@end

@interface LEEStickyContainer : UIView
@property(nonatomic, weak) LEEKeyboardStickyView *owner;
@end

@implementation LEEStickyContainer
- (void)didMoveToWindow {
    [super didMoveToWindow];
    [self.owner updateAttachment];
}
@end

// The marker fills the docked keyboard guide of a private view covering the Lynx root.
// Auto Layout wakes the sampler on geometry changes, including interactive dismissal.
@interface LEEKeyboardMarker : UIView
@property(nonatomic, weak) LEEKeyboardStickyView *owner;
@end

@implementation LEEKeyboardMarker
- (void)layoutSubviews {
    [super layoutSubviews];
    [self.owner wakeSampler];
}

- (void)tick:(CADisplayLink *)link {
    [self.owner sampleKeyboard];
}
@end

@implementation LEEKeyboardStickyView {
    UIView *_guideHost;
    LEEKeyboardMarker *_marker;
    CADisplayLink *_link;
    CGRect _layoutFrame;
    CGFloat _appliedInset;
    CGFloat _translation;
    BOOL _sampled;
    LEEKeyboardMotionState _motion;
}

LYNX_REGISTER_UI("lynx-keyboard-sticky-view")

- (UIView *)createView {
    LEEStickyContainer *view = [LEEStickyContainer new];
    view.owner = self;
    return view;
}

- (void)setFrame:(CGRect)frame {
    _layoutFrame = frame;
    [super setFrame:CGRectOffset(frame, 0, -_translation)];
}

- (void)applyHeight {
    CGFloat translation = MAX(0, _motion.height - _appliedInset);
    if (_translation == translation)
        return;
    _translation = translation;
    // Keep Lynx's logical frame and native hit testing in the same position.
    [super setFrame:CGRectOffset(_layoutFrame, 0, -translation)];
    [super frameDidChange];
}

LYNX_PROP_SETTER("applied-bottom-inset", setAppliedBottomInset, CGFloat) {
    _appliedInset = requestReset || !isfinite(value) ? 0 : MAX(0, value);
    [self applyHeight];
}

- (void)emitMotion {
    if (!self.eventSet[@"keyboardmotion"])
        return;
    LynxDetailEvent *event = [[LynxDetailEvent alloc]
        initWithName:@"keyboardmotion"
          targetSign:self.sign
              detail:@{@"height" : @(_motion.height), @"progress" : @(_motion.progress)}];
    [self.context.eventEmitter dispatchCustomEvent:event];
}

- (void)eventDidSet {
    [super eventDidSet];
    if (self.view.window)
        [self emitMotion];
}

- (void)stopTracking {
    [NSNotificationCenter.defaultCenter removeObserver:self
                                                  name:UIKeyboardDidChangeFrameNotification
                                                object:nil];
    [_link invalidate];
    _link = nil;
    [_guideHost removeFromSuperview];
    _guideHost = nil;
    _marker = nil;
}

- (void)dealloc {
    [self stopTracking];
}

- (void)updateAttachment {
    UIView *root = self.context.rootView;
    if (self.view.window && _guideHost && _guideHost.superview == root)
        return;
    [self stopTracking];
    _motion = (LEEKeyboardMotionState){0};
    _sampled = NO;
    [self applyHeight];
    if (!self.view.window || !root)
        return;

    if (@available(iOS 15.0, *)) {
        _guideHost = [[UIView alloc] initWithFrame:root.bounds];
        _guideHost.autoresizingMask =
            UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
        _guideHost.userInteractionEnabled = NO;
        _guideHost.accessibilityElementsHidden = YES;
        [root insertSubview:_guideHost atIndex:0];

        _marker = [LEEKeyboardMarker new];
        _marker.owner = self;
        _marker.translatesAutoresizingMaskIntoConstraints = NO;
        [_guideHost addSubview:_marker];
        UIKeyboardLayoutGuide *guide = _guideHost.keyboardLayoutGuide;
        if (@available(iOS 17.0, *))
            guide.usesBottomSafeArea = NO;
        [NSLayoutConstraint activateConstraints:@[
            [_marker.topAnchor constraintEqualToAnchor:guide.topAnchor],
            [_marker.bottomAnchor constraintEqualToAnchor:_guideHost.bottomAnchor],
            [_marker.leadingAnchor constraintEqualToAnchor:_guideHost.leadingAnchor],
            [_marker.widthAnchor constraintEqualToConstant:1],
        ]];
        UIWindow *window = self.view.window;
#if __IPHONE_OS_VERSION_MAX_ALLOWED >= 270000
        if (@available(iOS 27.0, *)) {
            _link = [window.windowScene displayLinkWithTarget:_marker selector:@selector(tick:)];
        } else
#endif
        {
            _link = [window.screen displayLinkWithTarget:_marker selector:@selector(tick:)];
        }
        if (!_link)
            _link = [CADisplayLink displayLinkWithTarget:_marker selector:@selector(tick:)];
        // Match the attached screen while tracking; UIKit may select a lower cadence.
        NSInteger maximumFPS = window.screen.maximumFramesPerSecond;
        if (maximumFPS > 0) {
            _link.preferredFrameRateRange =
                CAFrameRateRangeMake(MIN(30, maximumFPS), maximumFPS, maximumFPS);
        }
        [_link addToRunLoop:NSRunLoop.mainRunLoop forMode:NSRunLoopCommonModes];
        [NSNotificationCenter.defaultCenter addObserver:self
                                               selector:@selector(keyboardDidSettle:)
                                                   name:UIKeyboardDidChangeFrameNotification
                                                 object:nil];
        [_guideHost layoutIfNeeded];
        [self sampleKeyboard];
    } else {
        // iOS 12–14 retain ordinary container layout.
        [self emitMotion];
    }
}

- (void)keyboardDidSettle:(NSNotification *)notification {
    // Older keyboards can change fully shown height (language, accessory bar, rotation).
    // Only adopt an endpoint if the notification agrees with this root's own guide.
    NSValue *value = notification.userInfo[UIKeyboardFrameEndUserInfoKey];
    UIWindow *window = _guideHost.window;
    if (!window || !value ||
        ([notification.object isKindOfClass:UIScreen.class] &&
         notification.object != window.screen))
        return;
    CGRect screenFrame = value.CGRectValue;
    CGRect windowFrame = [window convertRect:screenFrame
                         fromCoordinateSpace:window.screen.coordinateSpace];
    // During an interactive drag UIKit may report a frame partly below the
    // window/screen. Its visible slice is not a new fully open keyboard height.
    BOOL docked =
        fabs(CGRectGetMaxY(windowFrame) - CGRectGetMaxY(window.bounds)) < 1 ||
        fabs(CGRectGetMaxY(screenFrame) - CGRectGetMaxY(window.screen.coordinateSpace.bounds)) < 1;
    CGRect frame = [_guideHost convertRect:windowFrame fromView:window];
    CGRect overlap = CGRectIntersection(_guideHost.bounds, frame);
    _motion.announcedOpenHeight = docked && !CGRectIsNull(overlap) &&
                                          CGRectGetMaxY(overlap) == CGRectGetMaxY(_guideHost.bounds)
                                      ? CGRectGetHeight(overlap)
                                      : 0;
    // The did-change notification and this root's Auto Layout pass can arrive
    // in either order. The sample consumes the endpoint when both agree.
    [self wakeSampler];
}

- (void)wakeSampler {
    _link.paused = NO;
}

- (void)sampleKeyboard {
    CALayer *layer = _marker.layer;
    CGFloat target = CGRectGetHeight(layer.bounds);
    CGFloat current = CGRectGetHeight((layer.presentationLayer ?: layer).bounds);
    CGFloat resting = 0;
    if (@available(iOS 17.0, *)) {
        // The private guide uses the root's bottom edge when closed.
    } else {
        resting = _guideHost.safeAreaInsets.bottom;
    }
    LEEKeyboardMotionState previous = _motion;
    LEEKeyboardMotionSample(&_motion, current, target, resting);
    if (!_sampled || _motion.height != previous.height || _motion.progress != previous.progress) {
        _sampled = YES;
        [self applyHeight];
        [self emitMotion];
    }
    if (fabs(current - target) < 0.01)
        _link.paused = YES;
}
@end
