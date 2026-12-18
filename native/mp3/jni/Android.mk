LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := fasih_mp3
LAME_SRC := $(wildcard $(LOCAL_PATH)/lame/libmp3lame/*.c)
LOCAL_SRC_FILES := fasih_mp3.c $(LAME_SRC:$(LOCAL_PATH)/%=%)
LOCAL_C_INCLUDES := $(LOCAL_PATH)/lame $(LOCAL_PATH)/lame/include $(LOCAL_PATH)/lame/libmp3lame
LOCAL_CFLAGS := -DHAVE_CONFIG_H -O2 -ffunction-sections -fdata-sections -fvisibility=hidden -Wno-shift-negative-value -Wno-absolute-value -Wno-tautological-pointer-compare -Wno-unused-parameter -Wno-sometimes-uninitialized
LOCAL_LDFLAGS := -Wl,--gc-sections -Wl,-z,max-page-size=16384
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)
