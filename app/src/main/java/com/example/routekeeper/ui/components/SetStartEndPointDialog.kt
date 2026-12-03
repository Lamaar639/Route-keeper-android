package com.example.routekeeper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.ui.theme.RouteTheme

@Composable
fun SetStartEndPointDialog(
    isStart: Boolean,
    currentStop: DeliveryStop?,
    otherStop: DeliveryStop? = null,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onConfirm: (name: String, address: String) -> Unit
) {
    val colors = RouteTheme.colors

    var name by remember { mutableStateOf(currentStop?.name ?: if (isStart) "Main Depot" else "Return Depot") }
    var address by remember { mutableStateOf(currentStop?.address ?: "") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(20.dp))
                .testTag("set_start_end_dialog"),
            color = colors.cardSurface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, colors.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(colors.brandPrimary.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isStart) Icons.Default.Warehouse else Icons.Default.Home,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isStart) "Set Start Point (Depot / Origin)" else "Set End Point (Return Depot / Home)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (isStart) "Route departure starts from here" else "Final stop returns here",
                                fontSize = 12.sp,
                                color = colors.textMuted
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textMuted)
                    }
                }

                // Name
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth().testTag("start_end_name_input"),
                    label = { Text("Location Name") },
                    placeholder = { Text(if (isStart) "e.g. Distribution Center #4" else "e.g. Home Depot") },
                    leadingIcon = {
                        Icon(Icons.Default.Business, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(18.dp))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.brandPrimary,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                // Address
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    modifier = Modifier.fillMaxWidth().testTag("start_end_address_input"),
                    label = { Text("Address or Postcode *") },
                    placeholder = { Text("e.g. Trafford Park, Manchester M17 1AB") },
                    leadingIcon = {
                        Icon(Icons.Default.LocationOn, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(18.dp))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.brandPrimary,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                // Quick copy from other point (Round-trip)
                if (!isStart && otherStop != null && otherStop.address.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            name = "Return to " + otherStop.name
                            address = otherStop.address
                        },
                        modifier = Modifier.fillMaxWidth().height(40.dp).testTag("start_end_round_trip_button"),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.Warehouse, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Round-trip: Same as Start (${otherStop.name})", fontSize = 12.sp, color = colors.brandPrimary)
                    }
                }

                // Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (currentStop != null) {
                        OutlinedButton(
                            onClick = onClear,
                            modifier = Modifier.weight(0.9f).height(48.dp).testTag("start_end_clear_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.dangerAccent.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.dangerAccent)
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear", fontSize = 13.sp)
                        }
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        Text("Cancel", color = colors.textMuted)
                    }

                    Button(
                        onClick = { onConfirm(name.ifBlank { if (isStart) "Start Depot" else "End Point" }, address) },
                        enabled = address.isNotBlank(),
                        modifier = Modifier.weight(1.3f).height(48.dp).testTag("start_end_save_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Point", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
