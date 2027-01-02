import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release builds come out of Gradle unsigned (app-release-unsigned.apk). They are signed by
// tools/release/sign-release.sh with APK Signature Scheme v3.2, a classical key together with a
// post-quantum one, which Gradle cannot write. Gradle must never sign a release itself: a build
// carrying only the classical signature could not be updated to a hybrid one by Android 17.

android {
    namespace = "ceo.villa.matty"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "ceo.villa.matty"
        minSdk = 37          // Android 17 only, like MarkOut
        targetSdk = 37
        versionCode = 50
        versionName = "0.1.49"
        // Phones are arm64; x86_64 keeps emulators working. libwebrtc is per-ABI, so
        // nothing else is packaged.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        // Where "About" and the plugin docs link to; override with -PmattyRepo=...
        buildConfigField("String", "REPO_URL", "\"${project.findProperty("mattyRepo") ?: "https://github.com/vvilla-01/matty"}\"")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // libwebrtc, for both processors, is compressed: 13 MB of the download instead of 28. Android
        // unpacks the one the phone needs as it installs.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.browser:browser:1.10.0")
    // Where an emoji starts and ends, for the text boxes. Compose brings it; MattyApp sets it up, with
    // the list tools/emoji/make-emoji-list.py makes (assets/emoji.list): make it again with a new version.
    implementation("androidx.emoji2:emoji2:1.7.0")
    // The newest fixes of every part of Compose, together: Material 3 alone asks for an older set.
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    // M3 Expressive (LoadingIndicator, MaterialShapes, split buttons), as MarkOut uses.
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // Networking: REST + the Mattermost WebSocket.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okio:okio:3.19.0")

    // Images, animated GIF/WebP (ImageDecoder on API 28+), and video frames.
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-gif:3.7.0")
    implementation("io.coil-kt.coil3:coil-svg:3.7.0")

    // Video playback for clips and attachments (HLS for VillaNET clips/streams).
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")
    // Media goes through the same hardened OkHttp client as everything else.
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    // Videos made smaller before they are sent (H.264 and AAC in MP4), on the phone's own codecs.
    implementation("androidx.media3:media3-transformer:1.11.2")

    // The libraries Matty uses only through others, which ask for older ones. Raised here to the newest,
    // so that nothing stays behind until somebody else moves; docs/BUILDING.md says how to look them up.
    constraints {
        // Media3 asks for Guava 33.3.1, which has a known hole (GHSA-xxph-c9ww-hj94).
        implementation("com.google.guava:guava:33.8.0-android")
        implementation("com.google.errorprone:error_prone_annotations:2.54.0")
        implementation("org.jetbrains:annotations:26.1.0")
        implementation("androidx.annotation:annotation-experimental:1.6.0")
        implementation("androidx.appcompat:appcompat-resources:1.8.0")
        implementation("androidx.autofill:autofill:1.3.0")
        implementation("androidx.collection:collection:1.7.0")
        implementation("androidx.collection:collection-ktx:1.7.0")
        implementation("androidx.concurrent:concurrent-futures:1.3.0")
        implementation("androidx.customview:customview:1.2.0")
        implementation("androidx.customview:customview-poolingcontainer:1.1.0")
        implementation("androidx.navigationevent:navigationevent:1.2.0")
        implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
        implementation("androidx.recyclerview:recyclerview:1.4.0")
        implementation("androidx.tracing:tracing:2.0.5")
        implementation("androidx.versionedparcelable:versionedparcelable:1.2.1")
        implementation("androidx.window:window:1.5.1")
        implementation("androidx.window:window-core:1.5.1")
        implementation("org.jetbrains.androidx.lifecycle:lifecycle-common:2.11.0")
        implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime:2.11.0")
        implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
        implementation("org.jetbrains.androidx.savedstate:savedstate:1.4.0")
        implementation("org.jetbrains.androidx.savedstate:savedstate-compose:1.4.0")
        // JUnit 4.13.2 asks for Hamcrest 1.3.
        testImplementation("org.hamcrest:hamcrest-core:3.0")
    }

    // The test of AVIF for photos (AvifTest.kt), on the phone's own encoder. No native code, 57 KB.
    implementation("androidx.heifwriter:heifwriter:1.2.0")

    // WebRTC for the Matty plugin's WHEP stream playback (receive-only) and its voice channels
    // (audio both ways, to the plugin), with no ICE servers. Jitsi's build of libwebrtc (M155), which
    // has Google's own Java classes and no others: docs/BUILDING.md says what Matty asks of a build.
    implementation("org.jitsi:webrtc:155.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.5.0")
}

/**
 * Puts one of Matty's own functions in the place of one call of WebRTC's to Android, for what WebRTC has
 * no place for an app to do. It gets the object that was called and the same arguments, and its answer is
 * the call's. WebRtcCallsTest says when a new WebRTC has the call somewhere else.
 */
class WebRtcCall(private val owner: String, private val call: String, private val arguments: String, private val instead: String, next: ClassVisitor) :
    ClassVisitor(Opcodes.ASM9, next) {
    private var calls = 0

    override fun visitMethod(access: Int, name: String?, descriptor: String?, signature: String?, exceptions: Array<out String>?): MethodVisitor =
        object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
            override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                if (owner == this@WebRtcCall.owner && name == call && descriptor == "($arguments)I") {
                    calls++
                    super.visitMethodInsn(Opcodes.INVOKESTATIC, instead, name, "(L$owner;$arguments)I", false)
                } else super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
            }
        }

    override fun visitEnd() {
        check(calls == 1) { "WebRTC calls $owner.$call in $calls places, not in one: see app/build.gradle.kts" }
        super.visitEnd()
    }
}

/** A stream's sound goes to the phone's speaker by way of StreamSpeaker, which evens it out. */
abstract class WebRtcSpeaker : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData) = classData.className == "org.webrtc.audio.WebRtcAudioTrack\$AudioTrackThread"
    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        WebRtcCall("android/media/AudioTrack", "write", "Ljava/nio/ByteBuffer;II", "ceo/villa/matty/plugins/villanet/StreamSpeaker", nextClassVisitor)
}

/** Debug builds only: VoiceTestSignal can speak in place of what the microphone hears. */
abstract class WebRtcMicrophone : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData) = classData.className == "org.webrtc.audio.WebRtcAudioRecord\$AudioRecordThread"
    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        WebRtcCall("android/media/AudioRecord", "read", "Ljava/nio/ByteBuffer;I", "ceo/villa/matty/plugins/villanet/VoiceTestSignal", nextClassVisitor)
}

androidComponents {
    onVariants {
        it.instrumentation.transformClassesWith(WebRtcSpeaker::class.java, InstrumentationScope.ALL) {}
        if (it.buildType == "debug") it.instrumentation.transformClassesWith(WebRtcMicrophone::class.java, InstrumentationScope.ALL) {}
    }
}
