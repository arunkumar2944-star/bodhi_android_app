package com.prodigit.bodhiattendance.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prodigit.bodhiattendance.ui.common.BodhiOrbitLoadingComponent
import com.prodigit.bodhiattendance.ui.live.*

@Composable
fun PersonalInformationScreen(onBack: () -> Unit) {
    val live = liveUiState()
    val profile = live.profile
    if (profile == null && live.loading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            BodhiOrbitLoadingComponent()
        }
        return
    }
    PrototypePage("Personal Information", "Read-only CRM employee profile", onBack) {
        if (profile == null) DataUnavailable("Employee profile", live.errors["profile"] ?: live.errors["all"], false)
        else PrototypePanel {
            PrototypeHeading(Icons.Outlined.PersonOutline, "Employee profile", "Loaded from CRM", ProtoBlue)
            PrototypeDetail("Employee name", listOfNotNull(profile.first_name, profile.last_name).joinToString(" "))
            PrototypeDetail("User ID", profile.id.toString())
            PrototypeDetail("Role", profile.role ?: "Not supplied by CRM")
            PrototypeDetail("Email", profile.email ?: "Not supplied by CRM")
            PrototypeDetail("Phone", profile.phone ?: "Not supplied by CRM")
            PrototypeDetail("Department", "Not supplied by the profile API")
        }
        PrototypeInfo("Profile editing, password changes and leave management are handled in CRM.")
    }
}
