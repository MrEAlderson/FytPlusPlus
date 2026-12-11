/*
 * The binary interface of an Android audio effect library, as far as it is used here. The NDK does not
 * ship these headers; the layouts follow AOSP's system/audio_effect.h and hardware/audio_effect.h
 * (Android 13). The unit's audio service is 32-bit, so this is built for armeabi-v7a only.
 */
#pragma once

#include <stddef.h>
#include <stdint.h>

typedef struct {
    uint32_t timeLow;
    uint16_t timeMid;
    uint16_t timeHiAndVersion;
    uint16_t clockSeq;
    uint8_t node[6];
} effect_uuid_t;

typedef struct {
    effect_uuid_t type;
    effect_uuid_t uuid;
    uint32_t apiVersion;
    uint32_t flags;
    uint16_t cpuLoad;
    uint16_t memoryUsage;
    char name[64];
    char implementor[64];
} effect_descriptor_t;

typedef struct {
    size_t frameCount;
    union {
        void *raw;
        float *f32;
        int16_t *s16;
    };
} audio_buffer_t;

typedef struct {
    audio_buffer_t buffer;
    uint32_t samplingRate;
    uint32_t channels;
    struct {
        void *getBuffer;
        void *releaseBuffer;
        void *cookie;
    } bufferProvider;
    uint8_t format;
    uint8_t accessMode;
    uint16_t mask;
} buffer_config_t;

typedef struct {
    buffer_config_t inputCfg;
    buffer_config_t outputCfg;
} effect_config_t;

typedef struct {
    int32_t status;
    uint32_t psize;
    uint32_t vsize;
    char data[];
} effect_param_t;

enum {
    EFFECT_CMD_INIT = 0,
    EFFECT_CMD_SET_CONFIG = 1,
    EFFECT_CMD_RESET = 2,
    EFFECT_CMD_ENABLE = 3,
    EFFECT_CMD_DISABLE = 4,
    EFFECT_CMD_SET_PARAM = 5,
    EFFECT_CMD_GET_PARAM = 8,
    EFFECT_CMD_GET_CONFIG = 14,
};

#define EFFECT_FLAG_INSERT_FIRST (1u << 3)
#define EFFECT_FLAG_INSERT_LAST (2u << 3)
#define EFFECT_BUFFER_ACCESS_ACCUMULATE 2
#define AUDIO_FORMAT_PCM_16_BIT 1
#define AUDIO_FORMAT_PCM_FLOAT 5

#define EFFECT_CONTROL_API_VERSION 0x00020000u
#define EFFECT_LIBRARY_API_VERSION 0x00030000u
#define AUDIO_EFFECT_LIBRARY_TAG 0x41454C54u /* "AELT" */

struct effect_interface_s;
typedef struct effect_interface_s **effect_handle_t;

struct effect_interface_s {
    int32_t (*process)(effect_handle_t self, audio_buffer_t *in, audio_buffer_t *out);
    int32_t (*command)(effect_handle_t self, uint32_t cmdCode, uint32_t cmdSize, void *pCmdData,
                       uint32_t *replySize, void *pReplyData);
    int32_t (*get_descriptor)(effect_handle_t self, effect_descriptor_t *descriptor);
    int32_t (*process_reverse)(effect_handle_t self, audio_buffer_t *in, audio_buffer_t *out);
};

typedef struct {
    uint32_t tag;
    uint32_t version;
    const char *name;
    const char *implementor;
    int32_t (*create_effect)(const effect_uuid_t *uuid, int32_t sessionId, int32_t ioId,
                             effect_handle_t *handle);
    int32_t (*release_effect)(effect_handle_t handle);
    int32_t (*get_descriptor)(const effect_uuid_t *uuid, effect_descriptor_t *descriptor);
} audio_effect_library_t;
