package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.navigation.VioAppRoot
import com.example.ui.viewmodel.AgentsViewModel
import com.example.ui.viewmodel.LinuxViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.WorkspaceViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val mainVm: MainViewModel = viewModel()
            val linuxVm: LinuxViewModel = viewModel()
            val workspaceVm: WorkspaceViewModel = viewModel()
            val agentsVm: AgentsViewModel = viewModel()
            VioAppRoot(
                mainVm = mainVm,
                linuxVm = linuxVm,
                workspaceVm = workspaceVm,
                agentsVm = agentsVm
            )
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            (application as? VioTerminalApp)?.container?.terminalManager?.shutdownAll()
        }
        super.onDestroy()
    }
}
