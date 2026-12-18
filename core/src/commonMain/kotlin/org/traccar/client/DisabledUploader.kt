package org.traccar.client

internal class DisabledUploader : Uploader {
    override suspend fun upload(position: Position): Boolean {
        Log.log("Upload disabled: UDP key is not available")
        return false
    }
}
