import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
    id("com.google.devtools.ksp") version "2.0.21-1.0.28"
}

version = "1.2.0"

// системные части WebRTC и ffmpeg - только для той системы, где собираем
val natives = when {
    org.gradle.internal.os.OperatingSystem.current().isWindows -> "windows-x86_64"
    org.gradle.internal.os.OperatingSystem.current().isMacOsX -> "macosx-arm64"
    else -> "linux-x86_64"
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// Две копии XML-парсера приходят транзитивно и конфликтуют - как и в Android-версии
configurations.all { exclude(group = "xpp3", module = "xpp3_min") }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    implementation("org.igniterealtime.smack:smack-java8:4.4.8")
    implementation("org.igniterealtime.smack:smack-tcp:4.4.8")
    implementation("org.igniterealtime.smack:smack-im:4.4.8")
    implementation("org.igniterealtime.smack:smack-extensions:4.4.8")
    implementation("org.igniterealtime.smack:smack-experimental:4.4.8")
    implementation("org.igniterealtime.smack:smack-omemo:4.4.8")
    implementation("org.igniterealtime.smack:smack-omemo-signal:4.4.8")

    // Smack OMEMO задаёт AES-GCM параметры так, что стандартный поставщик Java их не принимает
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.sqlite:sqlite-bundled:2.5.2")
    ksp("androidx.room:room-compiler:2.7.2")

    // звук и видео: воспроизведение и запись голосовых (сборка LGPL). Лишние библиотеки JavaCV не берём
    implementation("org.bytedeco:javacv:1.5.14") { isTransitive = false }
    implementation("org.bytedeco:javacpp:1.5.14")
    implementation("org.bytedeco:ffmpeg:8.1.2-1.5.14")
    runtimeOnly("org.bytedeco:javacpp:1.5.14:$natives")
    runtimeOnly("org.bytedeco:ffmpeg:8.1.2-1.5.14:$natives")
    // звонки
    implementation("dev.onvoid.webrtc:webrtc-java:1.0.2")
    runtimeOnly("dev.onvoid.webrtc:webrtc-java:1.0.2:${natives.replace("macosx-arm64", "macos-aarch64")}")
    // резервная копия с телефона
    implementation("org.json:json:20240303")

    // шифрование пароля средствами Windows
    implementation("net.java.dev.jna:jna-platform:5.14.0")
}

compose.desktop {
    application {
        mainClass = "com.yarthorn.desktop.MainKt"
        // Java, которая ляжет внутрь программы. Для Linux берём Temurin: Java из Ubuntu тянет библиотеки самой Ubuntu
        System.getenv("YARTHORN_JDK")?.let { javaHome = it }
        // русские имена файлов в библиотеках ffmpeg; на Java 17 без этого берётся кодировка Windows-1251
        jvmArgs("-Dfile.encoding=UTF-8")
        // «gradlew run -Psecond»: вторая программа рядом, со своими данными в ~/yarthorn-test. Для проверки с пробным аккаунтом
        if (project.hasProperty("second")) jvmArgs("-Dyarthorn.home=" + File(System.getProperty("user.home"), "yarthorn-test").path)
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Yarthorn"
            packageVersion = "1.2.0"
            description = "Yarthorn"
            // jdk.naming.dns - поиск сервера по домену (SRV): без него установленная программа не подключится
            modules("java.naming", "jdk.naming.dns", "java.management", "java.security.sasl", "java.sql", "jdk.crypto.ec", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icon.ico"))
                menu = true
                shortcut = true
                perUserInstall = true
                // не менять: по этому номеру Windows понимает, что это обновление, а не новая программа
                upgradeUuid = "6b0f9f0a-52c7-4e0e-9d5e-2f4e7c1c8a31"
            }
            linux { iconFile.set(project.file("src/main/resources/icon.png")) }
        }
    }
}

// Готовая программа для любого Linux одним архивом, Java внутри.
// Собирать на Linux: YARTHORN_JDK=/путь/к/temurin-21 ./gradlew linuxArchive
val linuxArchive by tasks.registering(Tar::class) {
    dependsOn("createDistributable")
    compression = Compression.GZIP
    archiveFileName.set("yarthorn-${project.version}-linux-x64.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("linux"))
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    from("linux") { into("Yarthorn"); filePermissions { unix("755") } }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
