package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.ChartAnalysisViewModel
import com.example.ui.QuotexAnalyzerApp
import com.example.ui.theme.QuotexM1AnalyzerTheme

class MainActivity : ComponentActivity() {

  private val viewModel: ChartAnalysisViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      QuotexM1AnalyzerTheme(themePreference = settings.themePreference) {
        QuotexAnalyzerApp(viewModel = viewModel)
      }
    }
  }
}
