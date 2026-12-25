// Iris / Minecraft built-in uniforms & vertex attributes for glslangValidator CI.
// Injected AFTER #version and #define GL43_CINEMA / GL41_COMPAT.

uniform float frameTimeCounter;
uniform float frameTime;
uniform int worldDay;
uniform int worldTime;
uniform int heldItemId;
uniform int heldItemId2;
uniform float viewWidth;
uniform float viewHeight;
uniform float aspectRatio;
uniform float near;
uniform float far;
uniform vec3 cameraPosition;
uniform vec3 previousCameraPosition;
uniform vec3 chunkOffset;
uniform mat4 modelViewMatrix;
uniform mat4 modelViewMatrixInverse;
uniform mat4 projectionMatrix;
uniform mat4 projectionMatrixInverse;
uniform mat3 normalMatrix;
uniform mat4 gbufferModelView;
uniform mat4 gbufferModelViewInverse;
uniform mat4 gbufferProjection;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
uniform mat4 shadowModelView;
uniform mat4 shadowModelViewInverse;
uniform mat4 shadowProjection;
uniform mat4 shadowProjectionInverse;
uniform vec3 sunPosition;
uniform vec3 moonPosition;
uniform vec3 shadowLightPosition;
uniform vec4 lightningBoltPosition;
uniform vec4 entityColor;
uniform int entityId;
uniform int blockEntityId;
uniform int renderStage;
const int MC_RENDER_STAGE_TERRAIN_SOLID = 12;
uniform int isEyeInWater;
uniform float rainStrength;
uniform vec3 fogColor;
uniform vec3 skyColor;
uniform float alphaTestRef;

uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform sampler2D normals;
uniform sampler2D specular;
uniform sampler2D depthtex0;
uniform sampler2D depthtex1;
uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex3;
uniform sampler2D colortex4;
uniform sampler2D colortex5;
uniform sampler2D colortex6;
uniform sampler2D shadowtex0;
uniform sampler2D shadowtex1;
uniform sampler2D shadowcolor0;
uniform sampler2D noisetex;

uniform sampler2D rnoiseDirTex;
uniform sampler2D rnoiseTex;
uniform sampler2D puddleNoiseTex;
uniform sampler2D puddleNoise2Tex;
uniform sampler2D waterNormalTex;
uniform sampler2D waterNoiseTex;
uniform sampler2D causticsTex;
uniform sampler2D superNoiseTex;
uniform sampler2D clouds2Tex;
uniform sampler2D starsTex;
uniform sampler2D vhsNoiseTex;
uniform sampler2D youCantEscapeTex;
uniform sampler2D creepyFace1Tex;
uniform sampler2D creepyFace2Tex;

#if defined(GL43_CINEMA) && defined(THEBACK_STAGE_FRAG)
uniform usampler3D voxelSampler;
#endif

#ifdef THEBACK_STAGE_VERT
in vec3 vaPosition;
in vec4 vaColor;
in vec2 vaUV0;
in ivec2 vaUV1;
in ivec2 vaUV2;
in vec3 vaNormal;
in vec4 at_tangent;
in vec4 at_midBlock;
in vec4 mc_Entity;
in vec2 mc_midTexCoord;
#endif
