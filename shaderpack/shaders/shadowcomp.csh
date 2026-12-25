#version 430 core
#define GL43_CINEMA
const ivec3 workGroups = ivec3(1, 1, 1);
#include "/program/shadowcomp.csh.glsl"
