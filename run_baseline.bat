@echo off
"%ANDROID_HOME%\platform-tools\adb.exe" shell am instrument -w -e class com.snaptask.app.benchmark.BaselineProfileGenerator -e androidx.benchmark.profileType baseline com.snaptask.app.benchmark/androidx.test.runner.AndroidJUnitRunner
