cmake_minimum_required(VERSION 3.22.1)
project(vio_pty C)

add_library(
    vio_pty
    SHARED
    vio_pty.c
)

find_library(log-lib log)

target_link_libraries(
    vio_pty
    ${log-lib}
)
