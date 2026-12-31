package com.languagechat.app

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

// The iPhone app starts here (called from iosApp/iosApp/ContentView.swift).
// The app itself (App.kt) is shared with the Android version.
fun MainViewController(): UIViewController = ComposeUIViewController { App() }
