import type { MainThread, NodesRef, Target } from '@lynx-js/types'
import { expectTypeOf } from 'vitest'
import type { KeyboardMotionEvent } from '../src/react/index.js'
import { KeyboardStickyView } from '../src/react/index.js'

export const sticky = (
    <KeyboardStickyView
        appliedBottomInset={16}
        className="composer"
        style={{ width: '100%' }}
        ref={(node) => expectTypeOf(node).toEqualTypeOf<NodesRef | null>()}
        bindkeyboardmotion={(event) => {
            expectTypeOf(event).toEqualTypeOf<KeyboardMotionEvent>()
            expectTypeOf(event.target).toEqualTypeOf<Target>()
            expectTypeOf(event.detail).toEqualTypeOf<{ height: number; progress: number }>()
        }}
        main-thread:bindkeyboardmotion={(event) => {
            'main thread'
            expectTypeOf(event.currentTarget).toEqualTypeOf<MainThread.Element>()
        }}
    >
        <view />
    </KeyboardStickyView>
)
