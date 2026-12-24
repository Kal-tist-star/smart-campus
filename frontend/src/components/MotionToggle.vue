<template>
  <button type="button" class="motion-toggle" :aria-label="paused ? '播放校园动效' : '暂停校园动效'"
          @click="paused = !paused">
    <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
      <path :d="paused ? 'M4 2L14 8L4 14Z' : 'M3 2H6V14H3ZM10 2H13V14H10Z'" />
    </svg>
  </button>
</template>

<script setup>
const paused = defineModel({ type: Boolean, required: true })
</script>

<style scoped>
  .motion-toggle {
    position: absolute; right: 12px; bottom: 12px; display: grid; place-items: center;
    width: 32px; height: 32px; border-radius: 50%; border: 1px solid #ffffff90;
    color: white; background: #172f49b8; cursor: pointer;
  }
  .motion-toggle:hover { background: #172f49; }
  .motion-toggle:focus-visible { outline: 2px solid white; outline-offset: 2px; }
</style>
