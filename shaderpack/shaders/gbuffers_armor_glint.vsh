#version 430 core
#define GL43_CINEMA
#define PASSTHROUGH_USE_TEXTURE 1
#define PASSTHROUGH_USE_TEXTURE_MATRIX 1
#define PASSTHROUGH_USE_LIGHTMAP 0
#define PASSTHROUGH_IS_LINE 0
#include "/program/gbuffers_passthrough.vsh.glsl"
