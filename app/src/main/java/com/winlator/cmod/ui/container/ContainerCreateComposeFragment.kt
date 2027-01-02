package com.winlator.cmod.ui.container

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.winlator.cmod.ui.theme.WinZTheme
import kotlinx.coroutines.launch

class ContainerCreateComposeFragment : Fragment() {
    private var leaving = false

    companion object {
        private const val ARG_EDIT_CONTAINER_ID = "edit_container_id"

        @JvmStatic
        fun forEdit(containerId: Int): ContainerCreateComposeFragment = ContainerCreateComposeFragment().apply {
            arguments = Bundle().apply { putInt(ARG_EDIT_CONTAINER_ID, containerId) }
        }
    }

    /** Goes back once. Making a container takes a while: by then the app can be in the background, or this screen gone. */
    private fun leave() {
        if (leaving || view == null) return
        leaving = true
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.withResumed { parentFragmentManager.popBackStack() }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        val editId = arguments?.getInt(ARG_EDIT_CONTAINER_ID, -1)?.takeIf { it > 0 }
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            WinZTheme {
                ContainerEditorV2(
                    editId = editId,
                    onBack = ::leave,
                    onCreated = ::leave
                )
            }
        }
    }
}
