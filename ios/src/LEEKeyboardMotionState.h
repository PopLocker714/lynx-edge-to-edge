#import <CoreGraphics/CoreGraphics.h>
#import <math.h>
#import <stdbool.h>

// The model layer describes the guide's layout target. The presentation layer
// supplies the visible height. Interactive dragging can keep both layers equal.
typedef struct {
    CGFloat height;
    CGFloat progress;
    CGFloat openHeight;
    CGFloat announcedOpenHeight;
} LEEKeyboardMotionState;

static inline void LEEKeyboardMotionSample(LEEKeyboardMotionState *state, CGFloat current,
                                           CGFloat target, CGFloat resting) {
    const CGFloat tolerance = 0.01;
    state->height = current > resting + tolerance ? current : 0;
    state->openHeight =
        fmax(state->openHeight, fmax(state->height, target > resting + tolerance ? target : 0));
    bool settled = fabs(current - target) < tolerance;
    if (settled && !state->height) {
        state->openHeight = 0;
    } else if (settled && state->announcedOpenHeight > 0 &&
               fabs(state->announcedOpenHeight - target) < 1) {
        // A smaller model height alone can be an interactive drag. UIKit must
        // also have reported a completely docked keyboard at this same height.
        state->openHeight = state->height;
        state->announcedOpenHeight = 0;
    }
    state->progress = state->openHeight > 0 ? fmin(1, state->height / state->openHeight) : 0;
}
