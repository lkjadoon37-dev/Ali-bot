package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
      val settingsResult = runCatching {
        viewModel.settings.collectAsStateWithLifecycle().value
      }
      val settings = settingsResult.getOrNull()
      if (settings != null) {
        QuotexM1AnalyzerTheme(themePreference = settings.themePreference) {
          QuotexAnalyzerApp(viewModel = viewModel)
        }
      } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(text = "Init error: ${settingsResult.exceptionOrNull()?.localizedMessage ?: "unknown"}")
        }
      }
    }
  }
}
