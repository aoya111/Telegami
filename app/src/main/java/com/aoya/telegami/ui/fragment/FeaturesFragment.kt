package com.aoya.telegami.ui.fragment

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceDataStore
import androidx.preference.PreferenceFragmentCompat
import com.aoya.telegami.R
import com.aoya.telegami.core.DeletedMessageFilter
import com.aoya.telegami.databinding.FragmentSettingsBinding
import com.aoya.telegami.service.PrefManager
import com.aoya.telegami.ui.util.navController
import com.aoya.telegami.ui.util.setEdge2EdgeFlags
import com.aoya.telegami.ui.util.setupToolbar
import com.aoya.telegami.util.toPascalCase
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class FeaturesFragment :
    Fragment(R.layout.fragment_settings),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
    private val binding by viewBinding(FragmentSettingsBinding::bind)

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        setupToolbar(
            toolbar = binding.toolbar,
            title = getString(R.string.title_features),
            navigationIcon = R.drawable.baseline_arrow_back_24,
            navigationOnClick = { navController.navigateUp() },
        )

        setEdge2EdgeFlags(binding.root)

        val wasReady = PrefManager.serviceReady.value
        if (childFragmentManager.findFragmentById(R.id.settings_container) == null) {
            childFragmentManager
                .beginTransaction()
                .replace(R.id.settings_container, SettingsPreferenceFragment())
                .commit()
        }
        if (!wasReady) {
            // The prefs rendered before the service bound are all defaults;
            // rebuild the screen once it is available.
            viewLifecycleOwner.lifecycleScope.launch {
                PrefManager.serviceReady.first { it }
                // Only refresh the root list; the user may have opened a
                // sub-screen while the service was binding.
                if (childFragmentManager.findFragmentById(R.id.settings_container) is SettingsPreferenceFragment) {
                    childFragmentManager
                        .beginTransaction()
                        .replace(R.id.settings_container, SettingsPreferenceFragment())
                        .commit()
                }
            }
        }
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat,
        pref: androidx.preference.Preference,
    ): Boolean {
        val fragment =
            childFragmentManager.fragmentFactory.instantiate(
                requireContext().classLoader,
                pref.fragment!!,
            )
        fragment.arguments = pref.extras
        childFragmentManager
            .beginTransaction()
            .replace(R.id.settings_container, fragment)
            .addToBackStack(null)
            .commit()
        return true
    }

    class SettingsPreferenceDataStore : PreferenceDataStore() {
        private val booleanKeys =
            setOf(
                "hideOnlineStatus",
                "hideTyping",
                "hideStoryViewStatus",
                "preventSecretMediaDeletion",
                "allowSaveVideos",
                "unlockChannelFeatures",
                "fakePremium",
                "disableAds",
            )

        private val stringKeys = setOf("boostDownload")

        private val multiSelectKeys = setOf("hideSeen", "markMessages", "showDeletedIn")

        override fun getBoolean(
            key: String,
            defValue: Boolean,
        ): Boolean =
            if (key in booleanKeys) {
                PrefManager.isFeatureEnabled(key.toPascalCase())
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }

        override fun getString(
            key: String,
            defValue: String?,
        ): String =
            if (key in stringKeys) {
                PrefManager.getFeatureValue(key.toPascalCase(), 0).toString()
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }

        override fun getStringSet(
            key: String,
            defValues: MutableSet<String>?,
        ): MutableSet<String> =
            if (key in multiSelectKeys) {
                val pascalKey = key.toPascalCase()
                val enabledOptions = mutableSetOf<String>()
                when (key) {
                    "hideSeen" -> {
                        if (PrefManager.isFeatureEnabled("HideSeenPrivateChat")) enabledOptions.add("private_chat")
                        if (PrefManager.isFeatureEnabled("HideSeenChannel")) enabledOptions.add("channel")
                    }

                    "markMessages" -> {
                        if (PrefManager.isFeatureEnabled("MarkMessagesDeleted")) enabledOptions.add("deleted")
                        if (PrefManager.isFeatureEnabled("MarkMessagesEdited")) enabledOptions.add("edited")
                    }

                    "showDeletedIn" -> {
                        val mode =
                            DeletedMessageFilter.effectiveMode(
                                PrefManager.getFeatureValue("ShowDeletedIn", -1),
                                PrefManager.isFeatureEnabled("ShowDeletedMessages"),
                            )
                        if (mode and DeletedMessageFilter.PRIVATE_CHATS != 0) enabledOptions.add("private_chat")
                        if (mode and DeletedMessageFilter.GROUPS != 0) enabledOptions.add("groups")
                        if (mode and DeletedMessageFilter.CHANNELS != 0) enabledOptions.add("channels")
                    }
                }
                enabledOptions
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }

        override fun putBoolean(
            key: String,
            value: Boolean,
        ) {
            if (key in booleanKeys) {
                PrefManager.setFeatureEnabled(key.toPascalCase(), value)
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }
        }

        override fun putString(
            key: String,
            value: String?,
        ) {
            if (key in stringKeys) {
                PrefManager.setFeatureValue(key.toPascalCase(), value!!.toInt())
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }
        }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ) {
            if (key in multiSelectKeys) {
                when (key) {
                    "hideSeen" -> {
                        PrefManager.setFeatureEnabled("HideSeenPrivateChat", values?.contains("private_chat") == true)
                        PrefManager.setFeatureEnabled("HideSeenChannel", values?.contains("channel") == true)
                    }

                    "markMessages" -> {
                        PrefManager.setFeatureEnabled("MarkMessagesDeleted", values?.contains("deleted") == true)
                        PrefManager.setFeatureEnabled("MarkMessagesEdited", values?.contains("edited") == true)
                    }

                    "showDeletedIn" -> {
                        var mode = 0
                        if (values?.contains("private_chat") == true) mode = mode or DeletedMessageFilter.PRIVATE_CHATS
                        if (values?.contains("groups") == true) mode = mode or DeletedMessageFilter.GROUPS
                        if (values?.contains("channels") == true) mode = mode or DeletedMessageFilter.CHANNELS
                        PrefManager.setFeatureValue("ShowDeletedIn", mode)
                    }
                }
            } else {
                throw IllegalArgumentException("Invalid key: $key")
            }
        }
    }

    class SettingsPreferenceFragment : PreferenceFragmentCompat() {
        override fun onCreatePreferences(
            savedInstanceState: Bundle?,
            rootKey: String?,
        ) {
            preferenceManager.preferenceDataStore = SettingsPreferenceDataStore()
            setPreferencesFromResource(R.xml.features, rootKey)
            findPreference<Preference>("clearDeletedMessages")?.setOnPreferenceClickListener {
                showClearDeletedDialog()
                true
            }
        }

        private fun showClearDeletedDialog() {
            var selected = 2
            AlertDialog
                .Builder(requireContext())
                .setTitle(R.string.feat_clear_deleted_messages)
                .setSingleChoiceItems(R.array.clear_deleted_ages, selected) { _, which ->
                    selected = which
                }.setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.feat_clear_deleted_confirm) { _, _ ->
                    PrefManager.setFeatureValue(
                        DeletedMessageFilter.CLEAR_DAYS_KEY,
                        CLEAR_AGE_DAYS[selected],
                    )
                    val next = PrefManager.getFeatureValue(DeletedMessageFilter.CLEAR_REQUEST_KEY, 0) + 1
                    PrefManager.setFeatureValue(DeletedMessageFilter.CLEAR_REQUEST_KEY, next)
                    Toast
                        .makeText(
                            requireContext(),
                            R.string.feat_clear_deleted_requested,
                            Toast.LENGTH_SHORT,
                        ).show()
                }.show()
        }

        private companion object {
            val CLEAR_AGE_DAYS = intArrayOf(7, 30, 90, 180, 365)
        }
    }
}
