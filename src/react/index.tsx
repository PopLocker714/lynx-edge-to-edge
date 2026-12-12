/**
 * Хуки и компоненты. Отдельная точка входа, чтобы ядро не тянуло
 * @lynx-js/react (он optional peer).
 *
 * ЭТОТ ФАЙЛ ШИПИТСЯ ИСХОДНИКОМ. `exports["./react"]` указывает на
 * src/react/index.tsx, а не на dist: JSX здесь обязан пройти через
 * ReactLynx-лоадер ПОТРЕБИТЕЛЯ, который превращает <view> в снапшоты.
 * Заранее скомпилированный jsx("view") падает в рантайме с
 * «Snapshot not found: view» на MTS и «BackgroundSnapshot not found: view»
 * на BTS (проверено на Pixel 9, T36 в lynx-lab). Rsbuild включает .tsx из
 * node_modules в JS-правило по умолчанию, и лоадеры ReactLynx висят на нём.
 *
 * Импорты только через имя пакета: иначе core соберётся дважды (dist и src)
 * и у хуков будет свой, отдельный кеш инсетов.
 *
 * Без useGlobalProps намеренно: его нет в ReactLynx 0.116, который везёт
 * rc-шаблон Sparkling. Реактивность даёт core: он слушает
 * `onGlobalPropsChanged` на GlobalEventEmitter (есть с 0.116) и будит
 * useSyncExternalStore. На MTS подписки нет и ре-рендеров тоже, там
 * значение читается синхронно из lynx.__globalProps на первом кадре.
 */
import type { ReactNode } from '@lynx-js/react'
import {
    forwardRef,
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useSyncExternalStore,
} from '@lynx-js/react'
import type { BaseEventOrig, MainThread, NodesRef, Target, ViewProps } from '@lynx-js/types'
import type {
    Edge,
    EdgeInsets,
    SafeAreaMode,
    SafeAreaSnapshot,
    SystemBarsEntry,
    SystemBarsProps,
} from '@lynx-lab/edge-to-edge'
import {
    getSafeAreaSnapshot,
    popStackEntry,
    pushStackEntry,
    replaceStackEntry,
    safeAreaCssVarString,
    subscribeSafeArea,
} from '@lynx-lab/edge-to-edge'

export function useSafeAreaSnapshot(): SafeAreaSnapshot {
    const subscribe = useCallback((onChange: () => void) => subscribeSafeArea(() => onChange()), [])
    return useSyncExternalStore(subscribe, getSafeAreaSnapshot, getSafeAreaSnapshot)
}

export function useSafeAreaInsets(): EdgeInsets {
    return useSafeAreaSnapshot().insets
}

export function useKeyboardHeight(): number {
    return useSafeAreaSnapshot().keyboardHeight
}

/** Height in logical pixels and visibility progress from 0 (hidden) to 1 (shown). */
export interface KeyboardMotionEvent<T = Target>
    extends BaseEventOrig<{ height: number; progress: number }, T> {
    type: 'keyboardmotion'
}

interface KeyboardMotionBindings {
    bindkeyboardmotion?: (event: KeyboardMotionEvent) => void
    'main-thread:bindkeyboardmotion'?: (event: KeyboardMotionEvent<MainThread.Element>) => void
}

declare module '@lynx-js/types' {
    interface IntrinsicElements {
        'lynx-keyboard-sticky-view': ViewProps &
            KeyboardMotionBindings & {
                'applied-bottom-inset'?: number
            }
    }
}

export interface KeyboardStickyViewProps extends ViewProps, KeyboardMotionBindings {
    /** Bottom inset already reserved by the containing layout, in logical pixels. */
    appliedBottomInset?: number
}

export const KeyboardStickyView = forwardRef<NodesRef, KeyboardStickyViewProps>(
    function KeyboardStickyView({ appliedBottomInset = 0, children, ...viewProps }, ref) {
        return (
            <lynx-keyboard-sticky-view
                {...viewProps}
                ref={ref}
                applied-bottom-inset={appliedBottomInset}
            >
                {children}
            </lynx-keyboard-sticky-view>
        )
    }
)

export interface SafeAreaProviderProps {
    children?: ReactNode | undefined
    className?: string | undefined
}

/**
 * Один <view>, который вешает CSS-переменные. Всё поддерево может писать
 * padding-top: var(--safe-area-inset-top). Переменные наследуются вниз,
 * инлайн-объявление поддерживается с Lynx 3.6.
 */
export function SafeAreaProvider(props: SafeAreaProviderProps) {
    const snapshot = useSafeAreaSnapshot()
    const style = useMemo(() => `${safeAreaCssVarString(snapshot)}flex:1;`, [snapshot])
    return (
        <view
            {...(props.className === undefined ? {} : { className: props.className })}
            style={style}
        >
            {props.children}
        </view>
    )
}

export interface SafeAreaViewProps {
    children?: ReactNode | undefined
    className?: string | undefined
    style?: string | undefined
    /** По умолчанию все четыре. Горизонтальные важны: альбомный вырез и iPad. */
    edges?: readonly Edge[] | undefined
    /** 'padding' (по умолчанию) или 'margin'. */
    mode?: SafeAreaMode | undefined
    /** Добавлять ли высоту клавиатуры к нижнему инсету. По умолчанию нет, как в iOS. */
    avoidKeyboard?: boolean | undefined
}

const ALL_EDGES: readonly Edge[] = ['top', 'right', 'bottom', 'left']

export function safeAreaViewStyle(
    snapshot: SafeAreaSnapshot,
    props: Pick<SafeAreaViewProps, 'edges' | 'mode' | 'avoidKeyboard' | 'style'>
): string {
    const { insets, keyboardHeight } = snapshot
    const edges = props.edges ?? ALL_EDGES
    const prop = props.mode === 'margin' ? 'margin' : 'padding'
    const bottom =
        props.avoidKeyboard === true ? Math.max(insets.bottom, keyboardHeight) : insets.bottom
    let style = ''
    if (edges.includes('top')) style += `${prop}-top:${insets.top}px;`
    if (edges.includes('right')) style += `${prop}-right:${insets.right}px;`
    if (edges.includes('bottom')) style += `${prop}-bottom:${bottom}px;`
    if (edges.includes('left')) style += `${prop}-left:${insets.left}px;`
    return style + (props.style ?? '')
}

export function SafeAreaView(props: SafeAreaViewProps) {
    const snapshot = useSafeAreaSnapshot()
    const style = safeAreaViewStyle(snapshot, props)
    return (
        <view
            {...(props.className === undefined ? {} : { className: props.className })}
            style={style}
        >
            {props.children}
        </view>
    )
}

/** Android system-bar controls via the entry stack; no native effect on iOS in v1. */
export function SystemBars(props: SystemBarsProps) {
    const entry = useRef<SystemBarsEntry | null>(null)
    useEffect(() => {
        entry.current = entry.current
            ? replaceStackEntry(entry.current, props)
            : pushStackEntry(props)
    }, [props.style, props.hidden])
    useEffect(
        () => () => {
            if (entry.current) popStackEntry(entry.current)
            entry.current = null
        },
        []
    )
    return null
}
