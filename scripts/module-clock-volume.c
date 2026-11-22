/* PulseAudio 16.1 module for LibreThing's private, single-stream pipe sink.
 * With flat volumes the stream gain moves to the sink. Android's media stream
 * applies that gain to the speaker, so PulseAudio must leave the FIFO at unity.
 */
#include <pulsecore/module.h>
#include <pulsecore/namereg.h>
#include <pulsecore/sink.h>

PA_MODULE_VERSION("16.1");
PA_MODULE_LOAD_ONCE(true);

static void android_handles_gain(pa_sink *sink) {
    (void)sink;
}

int pa__init(pa_module *module) {
    pa_sink *sink = pa_namereg_get(module->core, "clock", PA_NAMEREG_SINK);
    if (!sink || !pa_sink_flat_volume_enabled(sink))
        return -1;
    pa_sink_set_set_volume_callback(sink, android_handles_gain);
    return 0;
}

void pa__done(pa_module *module) {
    pa_sink *sink = pa_namereg_get(module->core, "clock", PA_NAMEREG_SINK);
    if (sink)
        pa_sink_set_set_volume_callback(sink, NULL);
}
