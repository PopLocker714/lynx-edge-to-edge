# @lynx-lab/edge-to-edge

> [English](./README.md) · **Русский**

[![CI](https://github.com/PopLocker714/lynx-edge-to-edge/actions/workflows/ci.yml/badge.svg)](https://github.com/PopLocker714/lynx-edge-to-edge/actions/workflows/ci.yml)
[![license](https://img.shields.io/github/license/PopLocker714/lynx-edge-to-edge?color=blue)](./LICENSE)

Safe area, инсеты, edge-to-edge и системные бары для [Lynx](https://lynxjs.org).
`react-native-edge-to-edge` плюс `react-native-safe-area-context` в одном пакете.

> Проверенные хосты описаны в [матрице совместимости](./docs/compatibility.ru.md).

## Поддержка платформ

| Возможность | Android | iOS |
|---|---|---|
| Safe-area updates / rotation | Реализовано, per view | Реализовано, per view |
| Перекрытие клавиатурой | API 30+; ниже ноль | Реализовано; multi-scene/floating QA требуется |
| `KeyboardStickyView` | Android 11 (API 30)+ | iOS 15+ |
| Style / visibility системных баров | Реализовано | No-op; status bar управляет native host |
| Ранние globalProps | Seed своего окна, затем точная геометрия view | Seed attached owner window, затем точная геометрия view |

| Проверяемая связка | Статус этой версии |
|---|---|
| Sparkling 2.1.0-rc.36 / Lynx 3.9 / ReactLynx 0.125 / Rsbuild 2 | Debug/Release и native geometry проверены; границы сценариев ниже |
| Исторический ReactLynx 0.116 / Rsbuild 1 | Только прежние evidence |
| Другие хосты Lynx | Не проверены |

Пакет объявляет Android 6 (API 23) и iOS 12 минимальными версиями ОС.
Проверка работы версии 0.2.0 на Android 6 и iOS 12 ещё предстоит.

## Назначение

Пакет доставляет изменяемые инсеты в `lynx.__globalProps.safeArea` и CSS custom properties.
Ранний seed относится только к известному окну владельца; вложенный view получает точную
геометрию после layout. Unattached iOS view ждёт attach/layout. Первый кадр проверяется отдельно
для каждого host; универсальной гарантии для произвольной геометрии нет.
Исходный iOS-контроллер Sparkling загружал шаблон до attach: первый кадр провалил проверку
в 3/3 записях. Полноэкранный host-adapter пробника на публичном `SPKContainerView`, который
загружает шаблон один раз после attach/layout, прошёл 3/3 записи симулятора (`a11a4dd`).
Это не исправляет стандартный контроллер Sparkling автоматически и не доказывает каждый
отображённый кадр. Первый кадр на физическом устройстве, произвольные embedded view и другие
host не проверены. Показ/скрытие клавиатуры iOS Release прошли с native input fixture на
симуляторе; физическая проверка открыта. Android Release rotation был заблокирован инструментом
в зафиксированной физической матрице. Remote JS/Android/iOS прошли на `b9a27f9`;
аудит зависимости picomatch завершился ошибкой.
Точный архив и результаты конфигураций — в [совместимости](./docs/compatibility.ru.md).

## Установка

```sh
bun add @lynx-lab/edge-to-edge
```

**Android** — manifest `ContentProvider` устанавливает наблюдение Activity до
`Application.onCreate`; публикация начинается при появлении окна/view.

Проверенный Sparkling host может сохранить устаревший autolink-реестр после
добавления библиотеки. Перед сборкой перегенерируйте варианты consumer, затем
проверьте наличие native module и provider:

```sh
./gradlew :app:generateDebugLynxLibraryRegistry :app:generateReleaseLynxLibraryRegistry --rerun-tasks
```

**iOS** — `pod install` регистрирует native-пакет. Для начального полноэкранного safe-area
seed host должен выполнить attach и layout контейнера до загрузки шаблона. Стандартный
контроллер Sparkling не обеспечивает этот порядок: нужен host-adapter и проверка его геометрии.
См. [контракт host](./docs/implementation.ru.md).

Требования: Lynx ≥ 3.9.0, ReactLynx ≥ 0.116, включённый Autolink в хосте
(в `rc`-шаблоне Sparkling он есть, в `latest` нет).

## Использование

```tsx
import { SafeAreaProvider, SafeAreaView, SystemBars } from '@lynx-lab/edge-to-edge/react'

export function App() {
    return (
        <SafeAreaProvider>
            <SystemBars style="auto" />
            <SafeAreaView><view /></SafeAreaView>
        </SafeAreaProvider>
    )
}
```

Дальше CSS или JS, оба реактивны:

```css
/* по CSS-переменной на инсет, наследуются всем поддеревом */
.header { padding-top: var(--safe-area-inset-top); }
.footer { padding-bottom: var(--safe-area-inset-bottom); }
```

```tsx
import { useSafeAreaInsets, useKeyboardHeight } from '@lynx-lab/edge-to-edge/react'

export function Screen() {
    const insets = useSafeAreaInsets()      // { top, right, bottom, left } в dp / pt
    const keyboard = useKeyboardHeight()    // 0, когда скрыта
    return <view style={`padding-top:${insets.top}px;padding-bottom:${Math.max(insets.bottom, keyboard)}px`} />
}
```

`<SafeAreaView edges={['top', 'bottom']} mode="padding" avoidKeyboard>` применяет инсеты
как padding или margin за вас.
На Android API 30+ задайте `android:windowSoftInputMode="adjustNothing"` для
Activity хоста, если за отступ под клавиатуру отвечает компонент.

### KeyboardStickyView (в разработке)

Компонент привязывает панель ввода к нижнему краю полноэкранной LynxView.
При ручной настройке Android зарегистрируйте `KeyboardStickyBehavior()` в
LynxViewBuilder и задайте `adjustNothing`. На iOS элемент регистрируется при
линковке pod. Целевые платформы для движения вслед за пристыкованной клавиатурой —
iOS 15+ и Android API 30+. На iOS 12–14 контейнер неподвижен. Геометрия на
границе safe area в iOS 15–16 и поведение старых Android ещё требуют проверки.

```tsx
import { KeyboardStickyView, useSafeAreaInsets } from '@lynx-lab/edge-to-edge/react'

export function Composer() {
    const { bottom } = useSafeAreaInsets()
    return (
        <KeyboardStickyView
            style={`position:absolute;bottom:${bottom}px;left:0;right:0;height:56px;`}
            appliedBottomInset={bottom}
        >
            <input placeholder="Message" />
        </KeyboardStickyView>
    )
}
```

Полноэкранный родитель оставляет место для движения и касаний. Пользовательские
transform задавайте дочернему элементу. Вертикальным сдвигом контейнера управляет
библиотека. В `bindkeyboardmotion` доступны `event.detail.height` (текущее перекрытие
LynxView в dp/pt) и `progress` (0 — скрыта, 1 — открыта). В `appliedBottomInset`
передавайте уже зарезервированный нижний отступ. За подъём панели должен отвечать один компонент.

На Android API 30+ панель обновляется в системном обработчике анимации клавиатуры.
В чате подключите `main-thread:bindkeyboardmotion` к панели. В этом же обработчике
основного потока задавайте высоту отступа под историей через
`Math.max(0, detail.height - bottom)`. Передайте тот же `bottom` в
`appliedBottomInset`. Элемент отступа должен находиться вне панели. Дополнительная
анимация и обновление состояния React на каждом кадре могут вызвать отставание.

На Android 15+ панель может учесть уточнённую высоту пристыкованной клавиатуры
уже во время открытия. При такой коррекции событие движения приходит до расчёта
раскладки. Если высота изменилась только после открытия, `progress` остаётся
равным 1, пока меняется `height`. Система может показать клавиатуру раньше,
чем приложение получит её окончательный размер. Тогда поле может ненадолго
оказаться под клавиатурой.

На iOS 15+ во время движения display link запрашивает максимальную частоту экрана
текущего окна и ставится на паузу в покое. Для iPhone с ProMotion включите Boolean
`CADisableMinimumFrameDurationOnPhone` в Info.plist **приложения**. Фактическую
частоту выбирает UIKit с учётом экрана, энергосбережения и температуры устройства.
События фонового JS сообщают об изменении геометрии; измерять FPS следует по
представленным кадрам.

## API

### `@lynx-lab/edge-to-edge/react`

| Экспорт | Что делает |
|---|---|
| `SafeAreaProvider` | Один `<view>`, который задаёт `--safe-area-inset-top/right/bottom/left` и `--safe-area-keyboard-height` |
| `SafeAreaView` | Применяет инсеты как `padding` (по умолчанию) или `margin`; `edges`, `avoidKeyboard` |
| `SystemBars` | Стиль и видимость баров Android; вложенные экземпляры образуют стек, побеждает самый глубокий; iOS — no-op |
| `useSafeAreaInsets()` | `EdgeInsets`, ре-рендер при изменении |
| `useSafeAreaSnapshot()` | Инсеты плюс `keyboardHeight`, `generation`, `edgeToEdge`, `source` |
| `useKeyboardHeight()` | Высота клавиатуры в dp / pt, Android API 30+ и iOS |

### `@lynx-lab/edge-to-edge`

| Экспорт | Что делает |
|---|---|
| `getSafeAreaInsets()`, `getSafeAreaSnapshot()` | Синхронное чтение; работает на обоих потоках, на главном читает `lynx.__globalProps` |
| `subscribeSafeArea(listener)` | Сразу отдаёт текущее значение, потом каждое изменение. Только фоновый поток |
| `refreshSafeArea()` | Перенакатывает окно и перечитывает инсеты; для хостов, где провайдер не отработал |
| `setSystemBarStyle('auto' \| 'inverted' \| 'light' \| 'dark')` | Цвет иконок статус-бара и навигации Android; iOS — no-op |
| `setSystemBarHidden(boolean)` | Android: скрыть/показать оба бара с обновлением инcетов; iOS — no-op |
| `safeAreaCssVarString(snapshot)` | Строка CSS-переменных, которую использует `SafeAreaProvider` |

`generation` это монотонный счётчик, общий для всех каналов доставки; разрыв означает
потерянное обновление, и значение стоит перечитать.

## Особенности платформ

**Android.** Edge-to-edge включается так же, как это делает `androidx.activity`, включая
`layoutInDisplayCutoutMode`, который и чинит альбомную ориентацию с вырезом. На
`targetSdk >= 35` система включает edge-to-edge принудительно, и пакет только отдаёт
инсеты. Инсеты это `systemBars() | displayCutout()`; клавиатура отдельным полем, как в
iOS. Ниже API 30 `keyboardHeight` всегда `0`.

**iOS.** Геометрию `LynxView` и размещение контента под системным UI определяет
нативный хост. Пакет получает инсеты через observer-вьюху внутри `LynxView`;
обновление safe area не требует скрывать бары или менять их стиль.
`setSystemBarStyle`, `setSystemBarHidden` и `<SystemBars>` в v1 управляют барами
**только на Android**; на iOS их нативные сеттеры ничего не делают.

Статус-бар iOS настраивается владеющим экраном контроллером через
[`preferredStatusBarStyle` и `prefersStatusBarHidden`](https://developer.apple.com/documentation/uikit/uiviewcontroller).
Пакет не требует `UIViewControllerBasedStatusBarAppearance = NO` и не меняет
политику статус-бара хоста. Navigation bar iOS — панель самого приложения;
у [индикатора Home](https://developer.apple.com/documentation/uikit/uiviewcontroller/prefershomeindicatorautohidden)
отдельная настройка автоматического скрытия, окончательное решение принимает ОС.
Это не Android system navigation bar, которым управляет данный API.

Текущий iOS snapshot возвращает `edgeToEdge: true` как предположение о хосте,
а не результат измерения геометрии view. Для layout используйте полученные инсеты.

**Несколько `LynxView`.** У каждого view свои `globalProps`, поэтому несколько view с
разными инсетами работают. Реестр живёт в процессе; снимки и поколения принадлежат отдельным view.

## Ручная регистрация

Если хост без Autolink:

```kotlin
LynxEnv.inst().registerModule("LynxEdgeToEdgeModule", LynxEdgeToEdgeModule::class.java)
```

```objc
[config registerModule:LynxEdgeToEdgeModule.class];
```

Android-хосты без `ContentProvider` (опт-аут через `tools:node="remove"`) могут сами
вызвать `EdgeToEdge.install(application)` или положиться на `refreshSafeArea()`.

## Тестирование

`@lynx-lab/edge-to-edge/testing` экспортирует `createFakeEdgeToEdge()`: фейк нативного
модуля плюс `lynx.__globalProps` и `GlobalEventEmitter`, для юнит-тестов и для Lynx
Explorer, где нативной половины нет.


## Документация

- [Реализация и ownership](./docs/implementation.ru.md)
- [Совместимость и обновления host](./docs/compatibility.ru.md)
- [Разработка и проверки](./CONTRIBUTING.ru.md)

Imperative bar API хранит максимум одну запись style и одну visibility. Вызов перекрывает прежние
записи только своего поля; update компонента сохраняет позицию, unmount восстанавливает следующую запись.

## Лицензия

Собственный код: [MIT](./LICENSE). Адаптированные сторонние материалы сохраняют
[исходные лицензии и уведомления](./THIRD_PARTY_NOTICES.ru.md).
