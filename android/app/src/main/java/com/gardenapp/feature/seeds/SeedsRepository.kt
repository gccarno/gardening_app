package com.gardenapp.feature.seeds

import android.net.Uri
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.core.model.Seed
import com.gardenapp.core.model.SeedAdded
import com.gardenapp.core.model.SeedList
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.network.toNetworkError
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SeedsRepository @Inject constructor(
    private val api: ApiService,
    private val photos: SeedPhotoReader,
) {
    suspend fun getSeeds(gardenId: Int): NetworkResult<SeedList> = call { api.getSeeds(gardenId) }

    suspend fun save(id: Int?, fields: Map<String, Any?>): NetworkResult<Seed> =
        call { if (id == null) api.createSeed(fields) else api.updateSeed(id, fields) }

    suspend fun setPhoto(id: Int, uri: Uri): NetworkResult<Seed> {
        val jpeg = photos.read(uri) ?: return NetworkResult.Error("Could not read that photo")
        return call {
            api.setSeedPhoto(
                id,
                MultipartBody.Part.createFormData("image", "photo.jpg", jpeg.toRequestBody("image/jpeg".toMediaType())),
            )
        }
    }

    suspend fun removePhoto(id: Int): NetworkResult<Seed> = call { api.removeSeedPhoto(id) }

    suspend fun delete(id: Int): NetworkResult<Unit> = call { api.deleteSeed(id); Unit }

    suspend fun addToGarden(id: Int, gardenId: Int): NetworkResult<SeedAdded> =
        call { api.addSeedToGarden(id, mapOf("garden_id" to gardenId)) }

    suspend fun findPlants(query: String): NetworkResult<List<LibraryListEntry>> =
        call { api.getLibrary(query = query, perPage = 6, bestMatch = true).entries }

    private inline fun <T> call(request: () -> T): NetworkResult<T> = try {
        NetworkResult.Success(request())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.toNetworkError("SeedsRepository")
    }
}
