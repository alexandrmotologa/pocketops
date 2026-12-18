package space.mtlglabs.pocketops

import android.app.Application
import space.mtlglabs.pocketops.data.local.PocketOpsDatabase
import space.mtlglabs.pocketops.data.security.EncryptedSettingsStore
import space.mtlglabs.pocketops.data.security.PinHasher
import space.mtlglabs.pocketops.data.sync.RetrofitRemoteRelayGateway
import space.mtlglabs.pocketops.data.sync.RoomLocalSyncStore
import space.mtlglabs.pocketops.data.sync.SyncRepository

class PocketOpsApp : Application() {

    lateinit var settingsStore: EncryptedSettingsStore
        private set

    lateinit var pinHasher: PinHasher
        private set

    lateinit var syncRepository: SyncRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = EncryptedSettingsStore(this)
        pinHasher = PinHasher(settingsStore)
        pinHasher.ensureDefaultPinIfUnset()

        val db = PocketOpsDatabase.getInstance(this)
        syncRepository = SyncRepository(
            local = RoomLocalSyncStore(db.dao()),
            remote = RetrofitRemoteRelayGateway()
        )
    }
}
