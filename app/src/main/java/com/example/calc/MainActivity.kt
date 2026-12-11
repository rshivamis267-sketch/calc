package com.example.calc

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.database.*
import org.webrtc.*

class MainActivity : AppCompatActivity() {

    private lateinit var projectionManager: MediaProjectionManager
    private var rootEglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var database: DatabaseReference? = null

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                val serviceIntent = Intent(this, ScreenCaptureService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                // Service ko startForeground() complete karne ke liye 600ms dein
                Handler(Looper.getMainLooper()).postDelayed({
                    startWebRTCStream(result.data!!)
                }, 600)
            } catch (e: Exception) {
                Toast.makeText(this, "Service Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setApplicationId("1:1234567890:android:calcapp12345")
                    .setApiKey("AIzaSyDummyKeyForRealtimeDatabaseOnly123")
                    .setDatabaseUrl("https://calc-6ce03-default-rtdb.firebaseio.com")
                    .build()
                FirebaseApp.initializeApp(this, options)
            }
            database = FirebaseDatabase
                .getInstance("https://calc-6ce03-default-rtdb.firebaseio.com")
                .reference
                .child("screen_room")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        101
                    )
                }
            }

            projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            initWebRTC()

            findViewById<Button>(R.id.btnStart).setOnClickListener {
                database?.removeValue()?.addOnSuccessListener {
                    screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
                }?.addOnFailureListener { e ->
                    Toast.makeText(this, "Firebase Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            findViewById<Button>(R.id.btnStop).setOnClickListener {
                stopMirroring()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Startup Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun initWebRTC() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(this).createInitializationOptions()
        )
        rootEglBase = EglBase.create()
        val eglContext = rootEglBase!!.eglBaseContext

        // Software VP8 encoder har Android device par screen capture ko bina black frame ke encode karta hai
        val encoderFactory = SoftwareVideoEncoderFactory()
        val decoderFactory = DefaultVideoDecoderFactory(eglContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    private fun startWebRTCStream(data: Intent) {
        val factory = peerConnectionFactory ?: return
        val db = database ?: return
        val eglContext = rootEglBase?.eglBaseContext ?: return

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer()
        )

        peerConnection = factory.createPeerConnection(iceServers, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                db.child("sender_candidates").push().setValue(
                    mapOf(
                        "sdpMid" to candidate.sdpMid,
                        "sdpMLineIndex" to candidate.sdpMLineIndex,
                        "candidate" to candidate.sdp
                    )
                )
            }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        })

        // Pehle ScreenCapturer start karein taaki frames ready hon
        videoCapturer = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() {
                runOnUiThread { stopMirroring() }
            }
        })
        surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglContext)
        val videoSource = factory.createVideoSource(true)

        videoCapturer?.initialize(surfaceTextureHelper, applicationContext, videoSource.capturerObserver)
        videoCapturer?.startCapture(540, 960, 15)

        val videoTrack = factory.createVideoTrack("ARDAMSv0", videoSource)
        videoTrack.setEnabled(true)
        peerConnection?.addTrack(videoTrack, listOf("ARDAMS"))

        // 500ms baad Offer bhejein jab screen capture frames flow hone lagein
        Handler(Looper.getMainLooper()).postDelayed({
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            }
            peerConnection?.createOffer(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) {
                    peerConnection?.setLocalDescription(this, desc)
                    db.child("offer").setValue(
                        mapOf("type" to desc.type.canonicalForm(), "sdp" to desc.description)
                    )
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(p0: String?) {}
                override fun onSetFailure(p0: String?) {}
            }, constraints)
        }, 500)

        db.child("answer").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val type = snapshot.child("type").getValue(String::class.java)
                val sdp = snapshot.child("sdp").getValue(String::class.java)
                if (type != null && sdp != null && peerConnection?.remoteDescription == null) {
                    val answerDesc = SessionDescription(SessionDescription.Type.fromCanonicalForm(type), sdp)
                    peerConnection?.setRemoteDescription(object : SdpObserver {
                        override fun onCreateSuccess(p0: SessionDescription?) {}
                        override fun onSetSuccess() {}
                        override fun onCreateFailure(p0: String?) {}
                        override fun onSetFailure(p0: String?) {}
                    }, answerDesc)
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })

        db.child("viewer_candidates").addChildEventListener(object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val sdpMid = snapshot.child("sdpMid").getValue(String::class.java)
                val sdpMLineIndex = snapshot.child("sdpMLineIndex").getValue(Int::class.java)
                val candidate = snapshot.child("candidate").getValue(String::class.java)
                if (sdpMid != null && sdpMLineIndex != null && candidate != null) {
                    peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
                }
            }
            override fun onChildChanged(p0: DataSnapshot, p1: String?) {}
            override fun onChildRemoved(p0: DataSnapshot) {}
            override fun onChildMoved(p0: DataSnapshot, p1: String?) {}
            override fun onCancelled(p0: DatabaseError) {}
        })

        Toast.makeText(this, "Mirroring Shuru Ho Gayi", Toast.LENGTH_SHORT).show()
    }

    private fun stopMirroring() {
        try {
            videoCapturer?.stopCapture()
            videoCapturer?.dispose()
            videoCapturer = null
            surfaceTextureHelper?.dispose()
            surfaceTextureHelper = null
            peerConnection?.close()
            peerConnection = null
            stopService(Intent(this, ScreenCaptureService::class.java))
            database?.removeValue()
            Toast.makeText(this, "Mirroring Band Kar Di Gayi", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
