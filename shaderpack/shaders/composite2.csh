#version 430 core
#define GL43_CINEMA
const ivec3 workGroups = ivec3(64, 1, 1);
#include "/program/composite2.csh.glsl"
