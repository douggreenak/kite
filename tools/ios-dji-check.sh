#!/bin/bash
# Type-checks the iPhone app's DJI version on a Mac without Xcode, in seconds. Run ios-dji-setup.sh once first.
# --refresh: rebuild the shared code's headers, needed after core/ changes. The build "fails" at the last step without Xcode; that is expected.
ROOT=$(cd "$(dirname "$0")/.." && pwd)
HOST=${KITE_MAC:-$(ssh -o BatchMode=yes -o ConnectTimeout=6 mac-vm true 2>/dev/null && echo mac-vm || echo intel-mac)}
if [ "${1:-}" = --refresh ]; then
cd "$ROOT"; tar czf - core/src | ssh "$HOST" 'cd ~/kite-test/tc/k && rm -rf core/src && tar xzf - &&  export JAVA_HOME=~/kite-test/jdk/Contents/Home KITE_CORE_ONLY=1; ./gradlew :core:linkDebugFrameworkMacosX64 --console=plain 2>&1 | grep "^e: file"; ls -la core/build/bin/macosX64/debugFramework/KiteCore.framework/Versions/Current/Headers/KiteCore.h'
fi
cd "$ROOT/ios"; tar czf - App DJI | ssh "$HOST" 'cd ~/kite-test/tc; rm -rf App DJI; tar xzf -; S=$(xcrun --sdk macosx --show-sdk-path); I=$S/System/iOSSupport; T="-target x86_64-apple-ios17.0-macabi -sdk $S -Fsystem $I/System/Library/Frameworks -I $I/usr/lib/swift"
if [ ! -f mods/RTMPHaishinKit.swiftmodule ]; then mkdir -p mods; cat > mods/H.swift <<X
import AVFoundation
public enum Scaling { case letterbox }
public struct VideoCodecSettings { public init(videoSize: CGSize, bitRate: Int, profileLevel: String, scalingMode: Scaling, maxKeyFrameIntervalDuration: Int32, allowFrameReordering: Bool?) {} }
X
cat > mods/R.swift <<X
import AVFoundation
import HaishinKit
public struct Info { public var byteCount: Int }
public actor RTMPConnection { public init() {}; public var connected: Bool { true }; public func connect(_ s: String) async throws -> Int { 0 }; public func close() async throws {} }
public actor RTMPStream { public init(connection: RTMPConnection) {}; public var info: Info { Info(byteCount: 0) }; public func setVideoSettings(_ v: VideoCodecSettings) throws {}; public func append(_ b: CMSampleBuffer) {}; public func append(_ b: AVAudioBuffer, when: AVAudioTime) {}; public func publish(_ s: String?) async throws -> Int { 0 }; public func close() async throws -> Int { 0 } }
X
xcrun swiftc -emit-module -module-name HaishinKit ${=T} -o mods/HaishinKit.swiftmodule mods/H.swift && xcrun swiftc -emit-module -module-name RTMPHaishinKit ${=T} -I mods -o mods/RTMPHaishinKit.swiftmodule mods/R.swift; fi
xcrun swiftc -typecheck -swift-version 5 ${=T} -I mods -F fw -F sdk/iOS_Mobile_SDK -F k/core/build/bin/macosX64/debugFramework -Xcc -Wno-everything -Xcc -IDJIWidget/FFmpeg/FFmpeg.framework/Headers -Xcc -IDJIWidget/FFmpeg -Xcc -I$HOME/kite-test/tc/stub $(find App DJI -name "*.swift") 2>&1 | grep -E "error|warning: (var|unused)|note: .*candidate" | grep -v "^ *|" | sort | uniq -c | sort -rn | cut -c1-330 | head -50; echo "checked"'
