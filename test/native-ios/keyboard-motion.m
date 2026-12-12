#import "LEEKeyboardMotionState.h"
#import <assert.h>

int main(void) {
    LEEKeyboardMotionState state = {0};
    LEEKeyboardMotionSample(&state, 170, 340, 0);
    assert(state.height == 170 && state.progress == 0.5);
    LEEKeyboardMotionSample(&state, 340, 340, 0);
    assert(state.progress == 1);

    // Notification first: UIKit announces a shorter docked keyboard while
    // both layers still have the old size. Consume it only at its endpoint.
    state.announcedOpenHeight = 280;
    LEEKeyboardMotionSample(&state, 340, 340, 0);
    assert(state.announcedOpenHeight == 280);
    LEEKeyboardMotionSample(&state, 300, 280, 0);
    assert(state.progress < 1 && state.announcedOpenHeight == 280);
    LEEKeyboardMotionSample(&state, 280, 280, 0);
    assert(state.height == 280 && state.progress == 1);

    // An interactive drag can leave model and presentation at exactly the
    // same intermediate height for many frames. Cancel, then finish the drag.
    LEEKeyboardMotionSample(&state, 140, 140, 0);
    assert(state.progress == 0.5);
    LEEKeyboardMotionSample(&state, 280, 280, 0);
    assert(state.progress == 1);
    LEEKeyboardMotionSample(&state, 140, 0, 0);
    assert(state.progress == 0.5);
    LEEKeyboardMotionSample(&state, 0, 0, 0);
    assert(state.height == 0 && state.progress == 0 && state.openHeight == 0);

    // Notification last, and the pre-iOS 17 guide with a resting safe area.
    LEEKeyboardMotionSample(&state, 340, 340, 34);
    LEEKeyboardMotionSample(&state, 280, 280, 34);
    assert(state.progress < 1);
    state.announcedOpenHeight = 280;
    LEEKeyboardMotionSample(&state, 280, 280, 34);
    assert(state.progress == 1);
    LEEKeyboardMotionSample(&state, 34, 34, 34);
    assert(state.height == 0 && state.progress == 0);
    return 0;
}
