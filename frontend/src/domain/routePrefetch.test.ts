import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  ROUTE_VIEW_LOADERS,
  normalizePrefetchPath,
  prefetchRoute,
  prefetchRoutes,
  resetPrefetchedRoutes,
} from './routePrefetch'

describe('routePrefetch', () => {
  beforeEach(() => {
    resetPrefetchedRoutes()
  })

  afterEach(() => {
    resetPrefetchedRoutes()
    vi.restoreAllMocks()
  })

  it('normalizes query/hash and /experiments alias paths cleanly', () => {
    expect(normalizePrefetchPath('/courses?courseId=1#section-2')).toBe('/courses')
    expect(normalizePrefetchPath('/experiments?taskId=3')).toBe('/admin/experiments')
    expect(normalizePrefetchPath('/dashboard')).toBe('/dashboard')
  })

  it('deduplicates repeated prefetches and ignores unknown routes', () => {
    const dashboardSpy = vi.spyOn(ROUTE_VIEW_LOADERS, '/dashboard').mockResolvedValue({ default: {} as any })
    const practiceSpy = vi.spyOn(ROUTE_VIEW_LOADERS, '/practice').mockResolvedValue({ default: {} as any })

    prefetchRoute('/dashboard')
    prefetchRoute('/dashboard?foo=bar')
    prefetchRoutes(['/practice', '/non-existent-route', '/practice'])

    expect(dashboardSpy).toHaveBeenCalledTimes(1)
    expect(practiceSpy).toHaveBeenCalledTimes(1)
  })

  it('skips prefetching when navigator.connection.saveData is enabled', () => {
    const spy = vi.spyOn(ROUTE_VIEW_LOADERS, '/courses').mockResolvedValue({ default: {} as any })
    const originalNav = navigator as Navigator & { connection?: { saveData?: boolean } }
    const hadOwnConnection = Object.prototype.hasOwnProperty.call(originalNav, 'connection')
    const prevDescriptor = Object.getOwnPropertyDescriptor(originalNav, 'connection')

    Object.defineProperty(originalNav, 'connection', {
      value: { saveData: true },
      configurable: true,
    })

    prefetchRoute('/courses')
    expect(spy).not.toHaveBeenCalled()

    if (hadOwnConnection && prevDescriptor) {
      Object.defineProperty(originalNav, 'connection', prevDescriptor)
    } else {
      delete originalNav.connection
    }
  })
})
