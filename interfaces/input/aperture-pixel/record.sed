/val cameraController = LifecycleCameraController(applicationContext)/c\
    val slowMotion = MutableStateFlow(false)\
    private val shengMuxer = org.lineageos.aperture.ShengMuxerFactory()\
    val cameraController = LifecycleCameraController(applicationContext).apply {\
        setVideoCaptureMuxerFactory(shengMuxer)\
    }
/videoRecording.value = cameraController.startRecording(/i\
            shengMuxer.slowMotion = slowMotion.value && (_cameraConfiguration.value as? CameraConfiguration.Video)?.videoFrameRate?.value == 60
s/^                videoAudioConfig,$/                if (shengMuxer.slowMotion) AudioConfig.AUDIO_DISABLED else videoAudioConfig,/
