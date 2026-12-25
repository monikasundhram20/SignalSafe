package com.techtitans.signalsafe.activities

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.databinding.ActivityNearbyDevicesBinding
import com.techtitans.signalsafe.databinding.ItemPeerBinding
import com.techtitans.signalsafe.models.PeerDevice
import com.techtitans.signalsafe.utils.Constants

class NearbyDevicesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNearbyDevicesBinding
    private lateinit var adapter: PeerAdapter
    private val peers = mutableListOf<PeerDevice>()

    private val peerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshPeers()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNearbyDevicesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = PeerAdapter(peers) { peer ->
            BleMeshService.instance?.connectToAddress(peer.address)
        }
        binding.rvPeers.layoutManager = LinearLayoutManager(this)
        binding.rvPeers.adapter = adapter

        binding.btnRescan.setOnClickListener {
            BleMeshService.start(this)
            BleMeshService.instance?.restartMeshAndScan()
            refreshPeers()
        }
        BleMeshService.instance?.restartMeshAndScan()
        refreshPeers()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(Constants.ACTION_PEER_LIST_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(peerReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(peerReceiver, filter)
        }
        refreshPeers()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(peerReceiver)
    }

    private fun refreshPeers() {
        val service = BleMeshService.instance
        peers.clear()
        peers.addAll(service?.getPeers().orEmpty())
        adapter.notifyDataSetChanged()

        binding.tvScanStatus.text = when {
            service == null || !service.isBluetoothEnabled() ->
                "Bluetooth is OFF — turn ON Bluetooth & Location, then tap Scan."
            !com.techtitans.signalsafe.location.OfflineLocationHelper.isLocationEnabled(this) ->
                "Location is OFF — turn ON Location (GPS) for Bluetooth discovery, then tap Scan."
            peers.isEmpty() ->
                "Scanning... Keep SignalSafe open with Bluetooth ON on both phones."
            else ->
                "Found ${peers.size} SignalSafe device(s) nearby."
        }
    }

    class PeerAdapter(
        private val items: List<PeerDevice>,
        private val onConnect: (PeerDevice) -> Unit
    ) : RecyclerView.Adapter<PeerAdapter.VH>() {

        class VH(val b: ItemPeerBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPeerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val peer = items[position]
            holder.b.tvPeerName.text = peer.name
            holder.b.tvPeerInfo.text = "${peer.address} • ${peer.rssi} dBm • ${if (peer.isConnected) "Connected" else "Nearby"}"
            holder.b.btnConnectPeer.text = if (peer.isConnected) "Connected" else "Connect"
            holder.b.btnConnectPeer.isEnabled = !peer.isConnected
            holder.b.btnConnectPeer.setOnClickListener { onConnect(peer) }
        }
    }
}
