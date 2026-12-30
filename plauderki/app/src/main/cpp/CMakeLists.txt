cmake_minimum_required(VERSION 3.22.1)
project(plaudermotor LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(ANDROID_ABI STREQUAL "arm64-v8a")
  set(GGML_SYSTEM_ARCH "ARM")
else()
  set(GGML_SYSTEM_ARCH "x86")
endif()

# A fixed version, so that every build uses the code that was tested.
include(FetchContent)
FetchContent_Declare(llama
  URL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/0447d8f3f12628cf0277c253d0e3291a64922957
  DOWNLOAD_NO_EXTRACT FALSE)
FetchContent_MakeAvailable(llama)

add_library(plaudermotor SHARED motor.cpp)
target_include_directories(plaudermotor PRIVATE ${llama_SOURCE_DIR}/common ${llama_SOURCE_DIR}/include ${llama_SOURCE_DIR}/ggml/include)
target_link_libraries(plaudermotor PRIVATE llama llama-common log)
