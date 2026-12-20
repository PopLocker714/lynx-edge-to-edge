import { afterEach, expect, test } from 'bun:test'
import { mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { verifyConsumerProfile } from '../consumer-package.mjs'

import {
    assertBindingFilesUnchanged,
    validateAndroidBinding,
    validateIOSBinding,
} from './bindings.mjs'

const temporary = []
afterEach(() => {
    for (const path of temporary.splice(0)) rmSync(path, { recursive: true, force: true })
})

function fixture() {
    const host = realpathSync(mkdtempSync(join(tmpdir(), 'lynx-binding-test-')))
    temporary.push(host)
    const installed = join(host, 'node_modules/@lynx-lab/edge-to-edge')
    const write = (path, value = '') => {
        mkdirSync(dirname(path), { recursive: true })
        writeFileSync(path, value)
        return path
    }
    const sources = [
        'LynxEdgeToEdgeModule.kt',
        'SafeAreaGeometry.kt',
        'ImeCorrection.kt',
        'ImeExtentQuery.kt',
        'ImeOpeningMotion.kt',
        'ImeReopen.kt',
        'KeyboardStickyBehavior.kt',
        'SafeAreaStore.kt',
        'EdgeToEdge.kt',
        'EdgeToEdgeInitProvider.kt',
    ].map((name) =>
        write(join(installed, 'android/src/main/java/dev/lynxlab/edgetoedge', name), name)
    )
    const project = {
        path: ':lynx_library__lynx_lab_app_lifecycle',
        directory: join(installed, 'android'),
        sources: { Debug: sources, Release: sources },
    }
    const android = { projects: [project], variants: {} }
    for (const variant of ['Debug', 'Release']) {
        android.variants[variant] = {
            projects: [project.path],
            runtime: {
                'com.tiktok.sparkling:sparkling': '2.1.0-rc.36',
                'org.lynxsdk.lynx:lynx': '3.9.0',
            },
            registry: [
                write(
                    join(
                        host,
                        'android/app/build/generated/source/lynxLibraryRegistry',
                        variant.toLowerCase(),
                        'com/lynx/tasm/library/LynxAutolinkGenerated.java'
                    ),
                    '"dev.lynxlab.edgetoedge.LynxLibraryProviderImpl"; ' +
                        'LynxLibraryRegistry.setupGlobal(context, PROVIDERS); ' +
                        'LynxLibraryRegistry.setup(builder, PROVIDERS);'
                ),
            ],
        }
    }
    const ios = {
        podPath: join(installed, 'ios'),
        project: join(host, 'ios/Pods/LynxEdgeToEdge.xcodeproj'),
        sources: [
            write(join(installed, 'ios/src/LynxEdgeToEdgeModule.m')),
            write(join(installed, 'ios/src/LEESafeAreaStore.m')),
            write(
                join(host, 'ios/Pods/Target Support Files/LynxEdgeToEdge/LynxEdgeToEdge-dummy.m')
            ),
        ],
        headers: [
            write(join(installed, 'ios/src/LynxEdgeToEdgeModule.h')),
            write(join(installed, 'ios/src/LEESafeAreaStore.h')),
            write(
                join(host, 'ios/Pods/Target Support Files/LynxEdgeToEdge/LynxEdgeToEdge-umbrella.h')
            ),
        ],
        registry: [
            write(
                join(host, 'ios/generated/lynx-library/LynxGeneratedLibraryRegistry.m'),
                '[config registerModule:NSClassFromString(@"LynxEdgeToEdgeModule") withName:@"LynxEdgeToEdgeModule"];'
            ),
            write(
                join(
                    host,
                    'ios/Pods/Target Support Files/LynxLibraryRegistry/LynxLibraryRegistry-dummy.m'
                )
            ),
        ],
        linkedTargets: {},
        sourceConfigurations: [write(join(host, 'ios/Pods/Target Support Files/Source.xcconfig'))],
    }
    for (const path of [
        'ios/Pods/LynxEdgeToEdge.xcodeproj/project.pbxproj',
        'ios/Pods/Pods.xcodeproj/project.pbxproj',
        'ios/Pods/LynxLibraryRegistry.xcodeproj/project.pbxproj',
        'ios/SparklingGo.xcodeproj/project.pbxproj',
        'ios/Podfile.lock',
    ])
        write(join(host, path))
    return { host, installed, android, ios, write }
}

test('binds compiler inputs and records hashes; changed inputs fail after build', () => {
    const f = fixture()
    const evidence = {
        android: validateAndroidBinding(f.host, f.installed, f.android),
        ios: validateIOSBinding(f.host, f.installed, f.ios),
    }
    expect(() => assertBindingFilesUnchanged(evidence)).not.toThrow()
    f.write(f.android.variants.Release.registry[0], 'stale')
    expect(() => assertBindingFilesUnchanged(evidence)).toThrow('Build input changed')
})

test('rejects a stale GlobalStore Gradle directory despite matching node_modules', () => {
    const f = fixture()
    f.android.projects[0].directory = '/old-global-store/android'
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow('projectDir')
})

test('detects changes to inspected iOS source configurations after build', () => {
    const f = fixture()
    const evidence = { ios: validateIOSBinding(f.host, f.installed, f.ios) }
    f.write(f.ios.sourceConfigurations[0], 'EXCLUDED_SOURCE_FILE_NAMES = Module.m')
    expect(() => assertBindingFilesUnchanged(evidence)).toThrow('Build input changed')
})

test('rejects a resolved SDK mismatch even when source binding is correct', () => {
    const f = fixture()
    f.android.variants.Release.runtime['org.lynxsdk.lynx:lynx'] = '4.0.1'
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow(
        'Release expected org.lynxsdk.lynx:lynx:3.9.0, resolved 4.0.1'
    )
})

test('rejects package project absent from Release runtime graph', () => {
    const f = fixture()
    f.android.variants.Release.projects = []
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow('does not link')
})

test('rejects stale Kotlin source even with a correct projectDir', () => {
    const f = fixture()
    f.android.projects[0].sources.Release = ['/old/LynxEdgeToEdgeModule.kt']
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow('compiler sources')
})

test('rejects registry outside actual supported Java compiler input', () => {
    const f = fixture()
    f.android.variants.Debug.registry = ['/some/uncompiled/LynxAutolinkGenerated.java']
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow('compiler input')
})

test('rejects compiled registry without provider; a commented registration does not count', () => {
    const f = fixture()
    f.write(
        f.android.variants.Debug.registry[0],
        '// "dev.lynxlab.edgetoedge.LynxLibraryProviderImpl"'
    )
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow(
        'does not register'
    )
})

test('rejects stale Pod lock path and stale PBXSources independently', () => {
    const f = fixture()
    expect(() =>
        validateIOSBinding(f.host, f.installed, { ...f.ios, podPath: '/old/ios' })
    ).toThrow('Podfile.lock')
    f.ios.sources[0] = '/old/ios/src/LynxEdgeToEdgeModule.m'
    expect(() => validateIOSBinding(f.host, f.installed, f.ios)).toThrow('source build phase')
})

test('rejects stale iOS registry source phase and missing module registration', () => {
    const f = fixture()
    expect(() =>
        validateIOSBinding(f.host, f.installed, { ...f.ios, registry: ['/old/registry.m'] })
    ).toThrow('Registry source build phase')
    f.write(
        f.ios.registry[0],
        '// [config registerModule:NSClassFromString(@"LynxEdgeToEdgeModule") withName:@"LynxEdgeToEdgeModule"];'
    )
    expect(() => validateIOSBinding(f.host, f.installed, f.ios)).toThrow('does not register')
})

test('rejects a missing Android provider compiler input', () => {
    const f = fixture()
    f.android.projects[0].sources.Release = f.android.projects[0].sources.Release.filter(
        (path) => !path.endsWith('/EdgeToEdgeInitProvider.kt')
    )
    expect(() => validateAndroidBinding(f.host, f.installed, f.android)).toThrow('compiler sources')
})

test('rejects missing iOS state owner source or header', () => {
    const f = fixture()
    expect(() =>
        validateIOSBinding(f.host, f.installed, {
            ...f.ios,
            sources: f.ios.sources.filter((path) => !path.endsWith('/LEESafeAreaStore.m')),
        })
    ).toThrow('source build phase')
    expect(() =>
        validateIOSBinding(f.host, f.installed, {
            ...f.ios,
            headers: f.ios.headers.filter((path) => !path.endsWith('/LEESafeAreaStore.h')),
        })
    ).toThrow('header build phase')
})

test('rejects the historical probe peer mismatch before native compilation', () => {
    const f = fixture()
    f.write(
        join(f.host, 'node_modules/@lynx-js/react/package.json'),
        JSON.stringify({ version: '0.116.5' })
    )
    expect(() => verifyConsumerProfile(f.host)).toThrow('Unsupported consumer JS profile')
    f.write(
        join(f.host, 'node_modules/@lynx-js/react/package.json'),
        JSON.stringify({ version: '0.125.0' })
    )
    f.write(
        join(f.host, 'node_modules/@lynx-js/types/package.json'),
        JSON.stringify({ version: '3.9.0' })
    )
    expect(() => verifyConsumerProfile(f.host)).toThrow('Unsupported consumer JS profile')
    f.write(
        join(f.host, 'node_modules/@lynx-js/types/package.json'),
        JSON.stringify({ version: '4.2.1' })
    )
    expect(verifyConsumerProfile(f.host)['@lynx-js/react']).toBe('0.125.0')
})
