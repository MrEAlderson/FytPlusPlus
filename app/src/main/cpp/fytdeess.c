/*
 * FYT++'s system effect, de-esser then leveler, loaded by the unit's audio service (see
 * SystemEffect.kt, which installs it). Everything here runs inside that service: a crash takes all audio down with it.
 */
#include <errno.h>
#include <stdlib.h>

#include "audio_effect_abi.h"
#include "debess.h"
#include "deess.h"
#include "level.h"

/* Must match SystemEffect.kt. */
static const effect_descriptor_t kDescriptor = {
        /* Android's "volume" type, not one of our own: as soon as any app uses an effect on its own
         * sound (the stock music player's visualizer does), Android suspends all effects on the
         * output mix but a few types. Of those, this is the one that nobody looks up by its type. */
        .type = {0x09e8ede0, 0xddde, 0x11db, 0xb4f6, {0x00, 0x02, 0xa5, 0xd5, 0xc5, 0x1b}},
        .uuid = {0x7b1c2a90, 0x5e3d, 0x4c8a, 0x9f21, {0x4d, 0x65, 0xa0, 0xe7, 0xc0, 0x02}},
        .apiVersion = EFFECT_CONTROL_API_VERSION,
        /* Before Android's own effects, so that loudness compensation acts on the leveled sound. */
        .flags = EFFECT_FLAG_INSERT_FIRST,
        .cpuLoad = 100,
        .memoryUsage = 96,
        .name = "FYT++ audio",
        .implementor = "FYT++",
};

/* Parameters: both the id and the value are one int32. */
enum {
    PARAM_LOW_HZ = 0,
    PARAM_HIGH_HZ = 1,
    PARAM_STRENGTH = 2,
    PARAM_MAX_CUT_DB = 3,
    PARAM_METHOD = 4,       /* the de-esser: one of METHOD_* */
    PARAM_INTENSITY = 5,    /* DeBess's controls, in percent */
    PARAM_SHARPNESS = 6,
    PARAM_DEPTH = 7,
    PARAM_FILTER = 8,
    PARAM_ONLY_REMOVED = 9, /* 1: play what the method takes away, to judge it by ear */
    PARAM_LEVEL_ON = 10,    /* the leveler and its controls, see level.h */
    PARAM_LEVEL_AMOUNT = 11,
    PARAM_LEVEL_TARGET = 12,
    PARAM_LEVEL_BOOST = 13,
    PARAM_LEVEL_REACTION = 14,
    PARAM_BLOCKS = 100,     /* read only: blocks processed so far */
    PARAM_CUT_TENTH_DB = 101 /* read only: cut in the last block */
};

enum { METHOD_OFF = -1, METHOD_ADAPTIVE = 0, METHOD_DEBESS = 1 };

typedef struct {
    const struct effect_interface_s *itfe; /* must be first */
    effect_config_t config;
    int configured, enabled, method, levelOn;
    deess_t dsp;
    debess_t debess;
    level_t level;
} context_t;

static int clampInt(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }

static int32_t process(effect_handle_t self, audio_buffer_t *in, audio_buffer_t *out) {
    context_t *c = (context_t *) self;
    if (!c || !in || !out || !in->raw || !out->raw || in->frameCount != out->frameCount) return -EINVAL;
    if (!c->configured) return -EINVAL;

    const int accumulate = c->config.outputCfg.accessMode == EFFECT_BUFFER_ACCESS_ACCUMULATE;
    const int isFloat = c->config.inputCfg.format == AUDIO_FORMAT_PCM_FLOAT;
    const int method = c->method;
    const debess_coefficients_t k = debess_coefficients(&c->debess, c->dsp.rate);
    const level_coefficients_t lk = level_coefficients(&c->level);
    /* Not while listening to what the de-esser removes: it would only be turned up. */
    const int leveling = c->enabled && c->levelOn && !(method != METHOD_OFF && c->dsp.onlyRemoved);
    for (size_t i = 0; i < in->frameCount; i++) {
        float l, r;
        if (isFloat) {
            l = in->f32[2 * i];
            r = in->f32[2 * i + 1];
        } else {
            l = in->s16[2 * i] / 32768.0f;
            r = in->s16[2 * i + 1] / 32768.0f;
        }
        if (c->enabled && method == METHOD_DEBESS) {
            const float dryL = l, dryR = r;
            l = debess_sample(&c->debess, &k, 0, l);
            r = debess_sample(&c->debess, &k, 1, r);
            c->debess.half ^= 1;
            if (c->dsp.onlyRemoved) {
                l = isfinite(dryL) ? dryL - l : 0;
                r = isfinite(dryR) ? dryR - r : 0;
            }
        } else if (c->enabled && method == METHOD_ADAPTIVE) {
            deess_frame(&c->dsp, &l, &r);
        }
        if (leveling) level_frame(&c->level, &lk, &l, &r);
        if (isFloat) {
            if (accumulate) { l += out->f32[2 * i]; r += out->f32[2 * i + 1]; }
            out->f32[2 * i] = l;
            out->f32[2 * i + 1] = r;
        } else {
            if (accumulate) {
                l += out->s16[2 * i] / 32768.0f;
                r += out->s16[2 * i + 1] / 32768.0f;
            }
            out->s16[2 * i] = (int16_t) clampInt((int) (l * 32768.0f), -32768, 32767);
            out->s16[2 * i + 1] = (int16_t) clampInt((int) (r * 32768.0f), -32768, 32767);
        }
    }
    return c->enabled ? 0 : -ENODATA;
}

static int setConfig(context_t *c, const effect_config_t *config) {
    const buffer_config_t *in = &config->inputCfg, *out = &config->outputCfg;
    if (in->samplingRate != out->samplingRate || in->format != out->format) return -EINVAL;
    if (in->format != AUDIO_FORMAT_PCM_FLOAT && in->format != AUDIO_FORMAT_PCM_16_BIT) return -EINVAL;
    if (in->channels != out->channels || __builtin_popcount(in->channels) != DEESS_CHANNELS) return -EINVAL;
    if (in->samplingRate < 8000 || in->samplingRate > 192000) return -EINVAL;
    const int rateChanged = !c->configured || c->config.inputCfg.samplingRate != in->samplingRate;
    c->config = *config;
    if (rateChanged) {
        deess_init(&c->dsp, (int) in->samplingRate);
        level_init(&c->level, (int) in->samplingRate);
        debess_reset(&c->debess);
    }
    c->configured = 1;
    return 0;
}

static void setParam(context_t *c, int32_t id, int32_t value) {
    switch (id) {
        case PARAM_LOW_HZ: c->dsp.lowHz = clampInt(value, 1000, 16000); break;
        case PARAM_HIGH_HZ: c->dsp.highHz = clampInt(value, 2000, 18000); break;
        case PARAM_STRENGTH: c->dsp.strength = clampInt(value, 0, 100); break;
        case PARAM_MAX_CUT_DB: c->dsp.maxCutDb = clampInt(value, 0, 30); break;
        case PARAM_METHOD:
            if (clampInt(value, METHOD_OFF, METHOD_DEBESS) != c->method) {
                /* Nothing left over from the last time this method ran. */
                if (c->configured) deess_reset(&c->dsp);
                debess_reset(&c->debess);
                c->method = clampInt(value, METHOD_OFF, METHOD_DEBESS);
            }
            break;
        case PARAM_INTENSITY: c->debess.intensity = clampInt(value, 0, 100); break;
        case PARAM_SHARPNESS: c->debess.sharpness = clampInt(value, 5, 100); break;
        case PARAM_DEPTH: c->debess.depth = clampInt(value, 0, 100); break;
        case PARAM_FILTER: c->debess.filter = clampInt(value, 1, 100); break;
        case PARAM_ONLY_REMOVED: c->dsp.onlyRemoved = value != 0; break;
        case PARAM_LEVEL_ON:
            if ((value != 0) != c->levelOn) {
                if (c->configured) level_reset(&c->level);
                c->levelOn = value != 0;
            }
            break;
        case PARAM_LEVEL_AMOUNT: c->level.amount = clampInt(value, 0, 100); break;
        case PARAM_LEVEL_TARGET: c->level.targetDb = clampInt(value, 8, 30); break;
        case PARAM_LEVEL_BOOST: c->level.maxBoostDb = clampInt(value, 0, 15); break;
        case PARAM_LEVEL_REACTION: c->level.reactionSec = clampInt(value, 1, 15); break;
        default: break;
    }
}

static int32_t command(effect_handle_t self, uint32_t cmdCode, uint32_t cmdSize, void *pCmdData,
                       uint32_t *replySize, void *pReplyData) {
    context_t *c = (context_t *) self;
    if (!c) return -EINVAL;
    const int hasStatusReply = replySize && pReplyData && *replySize >= sizeof(int32_t);

    switch (cmdCode) {
        case EFFECT_CMD_INIT:
            if (!hasStatusReply) return -EINVAL;
            *(int32_t *) pReplyData = 0;
            return 0;
        case EFFECT_CMD_SET_CONFIG:
            if (!pCmdData || cmdSize < sizeof(effect_config_t) || !hasStatusReply) return -EINVAL;
            *(int32_t *) pReplyData = setConfig(c, (const effect_config_t *) pCmdData);
            return 0;
        case EFFECT_CMD_GET_CONFIG:
            if (!replySize || !pReplyData || *replySize < sizeof(effect_config_t)) return -EINVAL;
            *(effect_config_t *) pReplyData = c->config;
            return 0;
        case EFFECT_CMD_RESET:
            if (c->configured) {
                deess_reset(&c->dsp);
                debess_reset(&c->debess);
                level_reset(&c->level);
            }
            return 0;
        case EFFECT_CMD_ENABLE:
        case EFFECT_CMD_DISABLE:
            if (!hasStatusReply) return -EINVAL;
            if (cmdCode == EFFECT_CMD_ENABLE && !c->enabled && c->configured) {
                deess_reset(&c->dsp);
                debess_reset(&c->debess);
                level_reset(&c->level);
            }
            c->enabled = cmdCode == EFFECT_CMD_ENABLE;
            *(int32_t *) pReplyData = 0;
            return 0;
        case EFFECT_CMD_SET_PARAM: {
            if (!pCmdData || cmdSize < sizeof(effect_param_t) + 8 || !hasStatusReply) return -EINVAL;
            const effect_param_t *p = (const effect_param_t *) pCmdData;
            if (p->psize != 4 || p->vsize != 4) return -EINVAL;
            int32_t id, value;
            memcpy(&id, p->data, 4);
            memcpy(&value, p->data + 4, 4);
            setParam(c, id, value);
            *(int32_t *) pReplyData = 0;
            return 0;
        }
        case EFFECT_CMD_GET_PARAM: {
            const uint32_t size = sizeof(effect_param_t) + 8;
            if (!pCmdData || cmdSize < sizeof(effect_param_t) + 4 || !replySize || !pReplyData
                    || *replySize < size) return -EINVAL;
            effect_param_t *p = (effect_param_t *) pReplyData;
            memcpy(p, pCmdData, sizeof(effect_param_t) + 4);
            if (p->psize != 4) return -EINVAL;
            int32_t id, value = 0;
            memcpy(&id, p->data, 4);
            p->status = 0;
            switch (id) {
                case PARAM_LOW_HZ: value = c->dsp.lowHz; break;
                case PARAM_HIGH_HZ: value = c->dsp.highHz; break;
                case PARAM_STRENGTH: value = c->dsp.strength; break;
                case PARAM_MAX_CUT_DB: value = c->dsp.maxCutDb; break;
                case PARAM_BLOCKS: value = (int32_t) c->dsp.blocks; break;
                case PARAM_CUT_TENTH_DB: value = (int32_t) (c->dsp.lastCutDb * 10); break;
                default: p->status = -EINVAL; break;
            }
            p->vsize = 4;
            memcpy(p->data + 4, &value, 4);
            *replySize = size;
            return 0;
        }
        default:
            /* Device, volume, audio mode and the like do not matter here. */
            if (hasStatusReply) *(int32_t *) pReplyData = 0;
            return 0;
    }
}

static int32_t getDescriptor(effect_handle_t self, effect_descriptor_t *descriptor) {
    if (!self || !descriptor) return -EINVAL;
    *descriptor = kDescriptor;
    return 0;
}

static const struct effect_interface_s kInterface = {process, command, getDescriptor, NULL};

static int isOurs(const effect_uuid_t *uuid) {
    return uuid && memcmp(uuid, &kDescriptor.uuid, sizeof(effect_uuid_t)) == 0;
}

static int32_t libraryCreate(const effect_uuid_t *uuid, int32_t sessionId, int32_t ioId,
                             effect_handle_t *handle) {
    (void) sessionId;
    (void) ioId;
    if (!handle || !isOurs(uuid)) return -EINVAL;
    context_t *c = (context_t *) calloc(1, sizeof(context_t));
    if (!c) return -ENOMEM;
    c->itfe = &kInterface;
    c->dsp.lowHz = 4500;
    c->dsp.highHz = 11000;
    c->dsp.strength = 30;
    c->dsp.maxCutDb = 6;
    c->debess.intensity = 40;
    c->debess.sharpness = 25;
    c->debess.depth = 5;
    c->debess.filter = 25;
    c->level.amount = 50;
    c->level.targetDb = 16;
    c->level.maxBoostDb = 6;
    c->level.reactionSec = 5;
    debess_reset(&c->debess);
    *handle = (effect_handle_t) &c->itfe;
    return 0;
}

static int32_t libraryRelease(effect_handle_t handle) {
    if (!handle) return -EINVAL;
    free(handle);
    return 0;
}

static int32_t libraryDescriptor(const effect_uuid_t *uuid, effect_descriptor_t *descriptor) {
    if (!descriptor || !isOurs(uuid)) return -EINVAL;
    *descriptor = kDescriptor;
    return 0;
}

__attribute__((visibility("default"))) audio_effect_library_t AELI = {
        .tag = AUDIO_EFFECT_LIBRARY_TAG,
        .version = EFFECT_LIBRARY_API_VERSION,
        .name = "FYT++ audio library",
        .implementor = "FYT++",
        .create_effect = libraryCreate,
        .release_effect = libraryRelease,
        .get_descriptor = libraryDescriptor,
};
