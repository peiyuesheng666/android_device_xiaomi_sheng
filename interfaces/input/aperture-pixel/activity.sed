/videoFrameRateButton.setOnClickListener { viewModel.cycleVideoFrameRate() }/c\
        videoFrameRateButton.setOnClickListener {\
            if (viewModel.videoFrameRate.value?.value == 60 && !viewModel.slowMotion.value) {\
                viewModel.slowMotion.value = true\
            } else {\
                viewModel.slowMotion.value = false\
                viewModel.cycleVideoFrameRate()\
            }\
        }
/viewModel.videoFrameRate.collectLatest { videoFrameRate ->/c\
            kotlinx.coroutines.flow.combine(viewModel.videoFrameRate, viewModel.slowMotion) { rate, slow ->\
                rate to slow\
            }.collectLatest { (videoFrameRate, slow) ->\
                if (videoFrameRate?.value != 60) viewModel.slowMotion.value = false
s/videoFrameRateButton.text = videoFrameRate?.let {/videoFrameRateButton.text = if (slow \&\& videoFrameRate?.value == 60) {\n                    if (resources.configuration.locales[0].language == "zh") "慢动作 2×" else "2× Slow-mo"\n                } else videoFrameRate?.let {/
/micButton.isVisible = cameraMode == CameraMode.VIDEO/c\
                if (cameraMode != CameraMode.VIDEO) viewModel.slowMotion.value = false
/viewModel.videoMicMode.collectLatest { videoMicMode ->/i\
            kotlinx.coroutines.flow.combine(viewModel.cameraMode, viewModel.slowMotion) { mode, slow ->\
                mode == CameraMode.VIDEO && !slow\
            }.collectLatest { micButton.isVisible = it }\
        }\
        launch {
s/micButton.isEnabled &&/micButton.isEnabled \&\& !viewModel.slowMotion.value \&\&/
s/true -> VideoStabilizationMode.getMode(cameraConfiguration.camera)/true -> if (cameraConfiguration.videoDynamicRange.dynamicRange == androidx.camera.core.DynamicRange.HLG_10_BIT) VideoStabilizationMode.OFF else VideoStabilizationMode.getMode(cameraConfiguration.camera)/
