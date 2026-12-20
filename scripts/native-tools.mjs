import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ktlintVersion = '1.7.1'
const ktlintHash = '5f3de4ee4014137b05c72ed68eb46fe686aeb11fbdef27faf77f55d51c1b2536'
const clangFormatVersion = '21.1.8'
const kotlinFiles = [
    'android/build.gradle.kts',
    'android/src/main/java/dev/lynxlab/edgetoedge/KeyboardStickyBehavior.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/LynxEdgeToEdgeModule.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/SafeAreaStore.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/EdgeToEdge.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/EdgeToEdgeInitProvider.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/SafeAreaGeometry.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/ImeCorrection.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/ImeExtentQuery.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/ImeOpeningMotion.kt',
    'android/src/main/java/dev/lynxlab/edgetoedge/ImeReopen.kt',
    'android/src/test/java/com/lynx/tasm/LynxView.kt',
    'android/src/test/java/com/lynx/react/bridge/JavaOnlyMap.kt',
    'android/src/test/java/dev/lynxlab/edgetoedge/SafeAreaGeometryTest.kt',
    'android/src/test/java/dev/lynxlab/edgetoedge/ImeCorrectionTest.kt',
    'android/src/test/java/dev/lynxlab/edgetoedge/ImeOpeningMotionTest.kt',
    'android/src/test/java/dev/lynxlab/edgetoedge/ImeReopenTest.kt',
    'android/src/test/java/dev/lynxlab/edgetoedge/SafeAreaStoreTest.kt',
    'android-check/settings.gradle.kts',
]
const objcFiles = [
    'ios/src/LynxEdgeToEdgeModule.m',
    'ios/src/LEESafeAreaStore.h',
    'ios/src/LEEKeyboardStickyView.m',
    'ios/src/LEEKeyboardMotionState.h',
    'test/native-ios/keyboard-motion.m',
    'ios/src/LynxEdgeToEdgeModule.h',
    'ios/src/LEESafeAreaStore.m',
    'test/native-ios/safe-area-store.m',
    'test/native-ios/include/Lynx/LynxEnv.h',
    'test/native-ios/include/Lynx/LynxViewClient.h',
    'test/native-ios/include/Lynx/LynxView.h',
    'test/native-ios/include/Lynx/LynxContext.h',
    'test/native-ios/include/Lynx/LynxLifecycleDispatcher.h',
    'test/native-ios/include/UIKit/UIKit.h',
]

export function checkKotlinFormat(write = false) {
    const jar = process.env.KTLINT_JAR ?? resolve('.tools', `ktlint-${ktlintVersion}.jar`)
    if (!existsSync(jar)) {
        mkdirSync('.tools', { recursive: true })
        execFileSync(
            'curl',
            [
                '--fail',
                '--location',
                '--output',
                jar,
                `https://repo.maven.apache.org/maven2/com/pinterest/ktlint/ktlint-cli/${ktlintVersion}/ktlint-cli-${ktlintVersion}-all.jar`,
            ],
            { stdio: 'inherit' }
        )
    }
    if (createHash('sha256').update(readFileSync(jar)).digest('hex') !== ktlintHash) {
        throw new Error(`ktlint checksum mismatch: ${jar}`)
    }
    execFileSync('java', ['-jar', jar, ...(write ? ['--format'] : []), ...kotlinFiles], {
        stdio: 'inherit',
    })
}

export function checkObjcFormat(write = false) {
    const executable = process.env.CLANG_FORMAT ?? resolve('.tools/clang-format/bin/clang-format')
    const version = execFileSync(executable, ['--version'], { encoding: 'utf8' })
    if (!version.includes(`version ${clangFormatVersion}`)) {
        throw new Error(`Expected clang-format ${clangFormatVersion}; got ${version}`)
    }
    execFileSync(executable, [...(write ? ['-i'] : ['--dry-run', '--Werror']), ...objcFiles], {
        stdio: 'inherit',
    })
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
    if (process.argv[2] !== 'format') throw new Error('Usage: bun scripts/native-tools.mjs format')
    checkKotlinFormat(true)
    checkObjcFormat(true)
}
