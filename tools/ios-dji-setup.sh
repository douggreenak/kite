#!/bin/bash
# Prepares a Mac for ios-dji-check.sh, all inside ~/kite-test on that Mac. Downloads a JDK, DJI's iOS headers and two libraries.
ROOT=$(cd "$(dirname "$0")/.." && pwd)
HOST=${KITE_MAC:-$(ssh -o BatchMode=yes -o ConnectTimeout=6 mac-vm true 2>/dev/null && echo mac-vm || echo intel-mac)}
cd "$ROOT"; H=$HOST; ssh $H 'mkdir -p ~/kite-test/tc/k'
tar czf - core gradle gradle.properties gradlew settings.gradle.kts build.gradle.kts --exclude=core/build | ssh $H 'cd ~/kite-test/tc/k && tar xzf - && sed -i "" "s/listOf(iosArm64(), iosSimulatorArm64())/listOf(macosX64())/" core/build.gradle.kts && printf "kotlin.native.ignoreDisabledTargets=true\nkotlin.apple.xcodeCompatibility.nowarn=true\nkotlin.native.cacheKind=none\n" >> gradle.properties'
ssh $H 'cd ~/kite-test; [ -d jdk ] || { curl -sfLo jdk.tgz "https://api.adoptium.net/v3/binary/latest/17/ga/mac/x64/jdk/hotspot/normal/eclipse" && mkdir jdk && tar xzf jdk.tgz -C jdk --strip-components 1; rm -f jdk.tgz; }; ls jdk
cd tc; mkdir -p sdk && cd sdk && curl -sfo d.zip https://terra-1-g.djicdn.com/71a7d383e71a4fb8887a310eb746b47f/msdk/iOS_Mobile_SDK_4.16.2_20221025.zip; unzip -qo d.zip "*DJISDK.framework/Headers/*" "*DJISDK.framework/Modules/*"; rm d.zip; cd ..
[ -d DJIWidget ] || git clone -q --depth 1 https://github.com/dji-sdk/DJIWidget.git; [ -d HK ] || git clone -q --depth 1 -b 2.2.5 https://github.com/HaishinKit/HaishinKit.swift.git HK; [ -d LB ] || git clone -q --depth 1 https://github.com/shogo4405/Logboard.git LB
mkdir -p stub/OpenGLES/ES2 stub/OpenGLES/ES3; printf "#pragma once\n#import <Foundation/Foundation.h>\n@interface EAGLContext : NSObject\n@end\n" > stub/OpenGLES/EAGL.h
printf "#pragma once\ntypedef unsigned int GLuint, GLenum, GLbitfield; typedef int GLint, GLsizei; typedef float GLfloat; typedef unsigned char GLubyte, GLboolean; typedef char GLchar; typedef void GLvoid;\ntypedef void *CVOpenGLESTextureCacheRef; typedef void *CVOpenGLESTextureRef;\n" > stub/OpenGLES/ES2/gl.h
for f in ES2/glext ES3/gl ES3/glext EAGLDrawable; do printf "#pragma once\n#import <OpenGLES/ES2/gl.h>\n" > stub/OpenGLES/$f.h; done; ls; du -sh .; df -h ~ | tail -1; ls HK HK/*/Sources 2>/dev/null; cat HK/Package.swift'
KITE_MAC=$HOST "$ROOT/tools/ios-dji-check.sh" --refresh
