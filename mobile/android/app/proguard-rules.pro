# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /usr/local/Cellar/android-sdk/24.3.3/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# Firebase Messaging brings in WorkManager, whose Room database is created by reflection at app start. R8 would
# otherwise remove the generated class's constructor and the release app would crash on launch.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
