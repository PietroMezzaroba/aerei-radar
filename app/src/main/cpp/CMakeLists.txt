cmake_minimum_required(VERSION 3.22)
project(aereiradar C)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_EXTENSIONS ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

# dump1090-fa decoder
set_source_files_properties(dump1090/dsp/generated/flavor.armv8_neon_simd.c PROPERTIES COMPILE_OPTIONS "-march=armv8-a+simd;-ffast-math")
add_library(decoder OBJECT
  dump1090/demod_2400.c dump1090/mode_s.c dump1090/mode_ac.c dump1090/crc.c dump1090/cpr.c
  dump1090/icao_filter.c dump1090/track.c dump1090/comm_b.c dump1090/convert.c dump1090/util.c
  dump1090/fifo.c dump1090/stats.c dump1090/ais_charset.c dump1090/adaptive.c dump1090/cpu.c
  dump1090/dsp/helpers/tables.c dump1090/dsp/generated/flavor.armv8_neon_simd.c
  dump1090/dsp/generated/flavor.generic.c dump1090/dsp/generated/dispatcher.c
  core.c)
target_include_directories(decoder PRIVATE . dump1090 rtlsdr/include)
target_compile_definitions(decoder PRIVATE STARCH_MIX_AARCH64 MODES_DUMP1090_VERSION="10.2" MODES_DUMP1090_VARIANT="aereiradar")
set_target_properties(decoder PROPERTIES POSITION_INDEPENDENT_CODE ON)

if(ANDROID)
  add_library(radio OBJECT
    libusb/core.c libusb/descriptor.c libusb/hotplug.c libusb/io.c libusb/sync.c libusb/strerror.c
    libusb/os/linux_usbfs.c libusb/os/events_posix.c libusb/os/threads_posix.c libusb/os/linux_netlink.c
    rtlsdr/librtlsdr.c rtlsdr/tuner_e4k.c rtlsdr/tuner_fc0012.c rtlsdr/tuner_fc0013.c
    rtlsdr/tuner_fc2580.c rtlsdr/tuner_r82xx.c)
  target_include_directories(radio PRIVATE libusb libusb/os rtlsdr/include)
  set_target_properties(radio PROPERTIES POSITION_INDEPENDENT_CODE ON)
  add_library(aereiradar SHARED jni.c $<TARGET_OBJECTS:decoder> $<TARGET_OBJECTS:radio>)
  target_link_libraries(aereiradar log m)
  target_link_options(aereiradar PRIVATE -Wl,-z,max-page-size=16384 -Wl,--no-undefined)
else()
  # Host tool used by tests/: decodes an IQ file and prints the snapshot
  target_compile_definitions(decoder PRIVATE CORE_NO_RTLSDR)
  add_executable(decode_iq ../../../../tests/decode_iq.c $<TARGET_OBJECTS:decoder>)
  target_include_directories(decode_iq PRIVATE .)
  target_link_libraries(decode_iq m)
  add_executable(realtime ../../../../tests/realtime.c $<TARGET_OBJECTS:decoder>)
  target_include_directories(realtime PRIVATE .)
  target_link_libraries(realtime m)
endif()
