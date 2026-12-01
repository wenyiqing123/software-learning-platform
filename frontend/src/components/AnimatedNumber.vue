<script setup lang="ts">
import { computed } from 'vue'
import {
  CHART_ANIMATION_DURATION_MS,
  CHART_UPDATE_DURATION_MS,
  formatAnimatedNumber,
  useSyncedCountUp,
} from '../composables/useSyncedCountUp'

const props = withDefaults(defineProps<{
  value?: number | null
  ready?: boolean
  inView?: boolean
  durationMs?: number
  updateDurationMs?: number
  decimals?: number | 'auto'
  useGrouping?: boolean
  prefix?: string
  suffix?: string
  showPlusSign?: boolean
  fallback?: string
  forceAnimate?: boolean
}>(), {
  value: null,
  ready: true,
  inView: true,
  durationMs: CHART_ANIMATION_DURATION_MS,
  updateDurationMs: CHART_UPDATE_DURATION_MS,
  decimals: 0,
  useGrouping: false,
  prefix: '',
  suffix: '',
  showPlusSign: false,
  fallback: '—',
  forceAnimate: false,
})

const { displayValue, targetValue } = useSyncedCountUp(() => props.value, {
  ready: () => props.ready,
  inView: () => props.inView,
  durationMs: props.durationMs,
  updateDurationMs: props.updateDurationMs,
  forceAnimate: props.forceAnimate,
})

const formattedText = computed(() =>
  formatAnimatedNumber(
    displayValue.value,
    {
      decimals: props.decimals,
      useGrouping: props.useGrouping,
      prefix: props.prefix,
      suffix: props.suffix,
      showPlusSign: props.showPlusSign,
      fallback: props.fallback,
    },
    targetValue.value,
  ),
)
</script>

<template>{{ formattedText }}</template>
