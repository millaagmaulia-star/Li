cmake_minimum_required(VERSION 3.22.1)

project("rsplive_dsp" LANGUAGES CXX)

find_package(oboe REQUIRED CONFIG)

add_library(
    rsplive_dsp
    SHARED
    DspEffects.cpp
    OboeAudioEngine.cpp
    native-lib.cpp
)

target_compile_features(rsplive_dsp PRIVATE cxx_std_17)

target_compile_options(
    rsplive_dsp
    PRIVATE
    -Wall
    -Wextra
    -O3
    -ffast-math
)

target_link_libraries(
    rsplive_dsp
    oboe::oboe
    log
    android
)
