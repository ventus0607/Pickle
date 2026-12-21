# 새빛 뷰어 (MomDocViewer) v2.3.0 — R8/ProGuard keep 규칙
# 릴리스 빌드: isMinifyEnabled = true, isShrinkResources = true
# (DEX 난독화 0% 경고 해소 — 2027-02 기한)
#
# 리플렉션·JNI·XML 인플레이션·WebView 브리지처럼 R8이 호출 관계를 추적하지 못하는
# 클래스/멤버를 보존한다. 라이브러리가 AAR 안에 넣어 주는 consumer proguard.txt 도 함께 적용된다.

# ---------------------------------------------------------------------------
# 0. 공통: 어노테이션·시그니처·바이트코드 메타데이터 보존
# ---------------------------------------------------------------------------
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, RuntimeVisibleTypeAnnotations
-keepattributes JavascriptInterface, MethodParameters
-keepattributes Exceptions

# 스택 트레이스에서 파일·줄 번호를 유지해 크래시 원인을 읽을 수 있게 한다
-renamesourcefileattribute SourceFile

# ---------------------------------------------------------------------------
# 1. 앱 자신의 진입점 (AndroidManifest·레이아웃에서 이름으로 참조)
# ---------------------------------------------------------------------------
-keep class com.saebit.viewer.App { *; }
-keep class com.saebit.viewer.MainActivity { *; }
-keep class com.saebit.viewer.DocumentActivity { *; }
-keep class com.saebit.viewer.DocumentActivity$PenBridge { *; }
-keep class com.saebit.viewer.PhotoPickerActivity { *; }
-keep class com.saebit.viewer.PhotoOrderActivity { *; }
-keep class com.saebit.viewer.ScanCaptureActivity { *; }
-keep class com.saebit.viewer.OcrReviewActivity { *; }
-keep class com.saebit.viewer.PdfToolsActivity { *; }

# 커스텀 뷰(XML 인플레이션: Context / AttributeSet 생성자)
-keepclasseswithmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep class com.saebit.viewer.SignaturePadView { *; }
-keep class com.saebit.viewer.ZoomPhotoView { *; }
-keep class com.saebit.viewer.PdfPageView { *; }
-keep class com.saebit.viewer.ZoomablePdfLayout { *; }

# WebView 자바스크립트 브리지 (@JavascriptInterface 메서드)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Parcelable / Serializable 형태로 주고받는 모델
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# ---------------------------------------------------------------------------
# 2. Kotlin 메타데이터·리플렉션 보조
# ---------------------------------------------------------------------------
-keep class kotlin.Metadata { *; }
-keep class kotlin.jvm.internal.** { *; }
-keepclassmembers class kotlin.** { <methods>; }
-dontwarn org.jetbrains.annotations.**

# ---------------------------------------------------------------------------
# 3. PDFBox-Android (PDF 파싱·글자 좌표·보안 핸들러·링크 주석·글리프 리소스)
#    SecurityHandler 는 리플렉션으로 생성되고 documentinterchange 패키지는 동적 참조된다.
# ---------------------------------------------------------------------------
-keep class com.tom_roush.pdfbox.** { *; }
-keep class * extends com.tom_roush.pdfbox.pdmodel.encryption.SecurityHandler { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**

# ---------------------------------------------------------------------------
# 4. hwplib (HWP 5.0 OLE2 바이너리 파서 — 내부에 재패키징된 Apache POI 포함)
#    레코드 리더/라이터가 클래스 이름·필드 구조에 의존하므로 전체를 보존한다.
# ---------------------------------------------------------------------------
-keep class kr.dogfoot.hwplib.** { *; }
-dontwarn kr.dogfoot.hwplib.**
-dontwarn org.apache.poi.**
-dontwarn org.apache.xmlbeans.**
-dontwarn org.openxmlformats.schemas.**

# ---------------------------------------------------------------------------
# 5. ML Kit 한국어 OCR (text-recognition-korean 16.0.1, bundled/오프라인)
#    JNI 네이티브 메서드 이름과 proto 필드(리플렉션)를 보존한다.
# ---------------------------------------------------------------------------
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_bundled_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepclassmembers class * extends com.google.android.gms.internal.mlkit_vision_text_bundled_common.zbuf {
    <fields>;
}
-keep class com.google.android.gms.common.internal.safeparcel.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.firebase.**

# ---------------------------------------------------------------------------
# 6. Google Play Billing Library v7 (billing-ktx 7.1.1)
#    AIDL 인터페이스·ProxyBillingActivity·protobuf 필드는 AAR consumer 규칙에서도
#    보존되지만, 난독화로 이름이 바뀌지 않도록 명시적으로 한 번 더 고정한다.
# ---------------------------------------------------------------------------
-keep class com.android.vending.billing.** { *; }
-keep class com.android.billingclient.** { *; }
-keep class com.google.android.gms.internal.play_billing.** { *; }
-keepclassmembers class * extends com.google.android.gms.internal.play_billing.zzhk {
    <fields>;
}
-dontwarn com.android.billingclient.**
-dontwarn com.google.android.gms.internal.play_billing.**
-dontwarn libcore.io.Memory
-dontwarn sun.misc.Unsafe
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**

# ---------------------------------------------------------------------------
# 7. Gson / kotlinx.serialization (리플렉션 직렬화 대비 — 현재 직접 의존은 없음)
# ---------------------------------------------------------------------------
-keep class com.google.gson.** { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep,allowobfuscation @interface kotlinx.serialization.Serializable
-keep,includedescriptorclasses class **$$serializer { *; }
-keepclassmembers class ** {
    *** Companion;
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn com.google.gson.**
-dontwarn kotlinx.serialization.**

# ---------------------------------------------------------------------------
# 8. AndroidX / Material / 기타
# ---------------------------------------------------------------------------
-dontwarn androidx.**
-dontwarn com.google.android.material.**
-keep class com.google.android.material.** { *; }
-keep class androidx.core.content.FileProvider { *; }
-dontwarn javax.xml.**
-dontwarn javax.naming.**
-dontwarn java.awt.**
