package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import com.example.data.GameDatabase
import com.example.data.GameRepository
import com.example.ui.AuraMergeApp
import com.example.ui.GameViewModel
import com.example.ui.GameViewModelFactory
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Initialize Room Database locally
        val db = Room.databaseBuilder(
            applicationContext,
            GameDatabase::class.java,
            "aura_merge.db"
        ).fallbackToDestructiveMigration().build()

        val repository = GameRepository(db.gameDao())
        
        // Load GameViewModel with factory injection
        val viewModel = ViewModelProvider(
            this,
            GameViewModelFactory(repository)
        )[GameViewModel::class.java]

        setContent {
            MyApplicationTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    content = { innerPadding ->
                        // The Screens layer automatically handles inner padding inside window insets
                        AuraMergeApp(viewModel = viewModel)
                    }
                )
            }
        }
    }
}
