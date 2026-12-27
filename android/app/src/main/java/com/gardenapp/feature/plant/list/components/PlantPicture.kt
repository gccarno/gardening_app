package com.gardenapp.feature.plant.list.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gardenapp.core.network.ServerConfig

/** A leaf shows until the picture loads, and stays if there isn't one. */
@Composable
fun PlantPicture(imageFilename: String?) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(56.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Icon(Icons.Default.Eco, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        if (imageFilename != null) {
            AsyncImage(
                model = plantImageUrl(imageFilename),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Generated pictures carry their own folder in the name; the rest are in plant_images. */
fun plantImageUrl(filename: String): String {
    val path = if ('/' in filename) filename else "plant_images/$filename"
    return "${ServerConfig.baseUrl}/static/$path"
}
