import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { cartApi, resetCartSession } from '@/api/cart'
import { useAuth } from '@/context/AuthContext'

const CartContext = createContext(null)

/**
 * Giỏ B2C gắn API /carts/current. Giá từ PriceResolver phía server.
 * - Chưa đăng nhập: giỏ tạm theo mã trên máy (X-Cart-Session).
 * - Đã đăng nhập: giỏ của tài khoản (API nhận ra qua JWT) — máy nào, ai đăng nhập tài khoản đó cũng thấy cùng giỏ.
 * - Vừa đăng nhập: gộp giỏ tạm vào giỏ tài khoản. Đăng xuất: đổi mã trên máy → giỏ về 0.
 */
export function CartProvider({ children }) {
  const { user } = useAuth()
  const userId = user?.id ?? null
  const lastUserId = useRef(userId)
  const [items, setItems] = useState([])
  const [totalItems, setTotalItems] = useState(0)
  const [totalAmount, setTotalAmount] = useState(0)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  const applyCart = useCallback((cart) => {
    setItems(cart.items || [])
    setTotalItems(cart.totalItems || 0)
    setTotalAmount(cart.totalAmount || 0)
  }, [])

  const refreshCart = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const cart = await cartApi.get()
      applyCart(cart)
    } catch (err) {
      setError(err?.message || 'Không tải được giỏ hàng')
      setItems([])
      setTotalItems(0)
      setTotalAmount(0)
    } finally {
      setLoading(false)
    }
  }, [applyCart])

  useEffect(() => {
    refreshCart()
  }, [refreshCart])

  // Đổi người dùng: đăng nhập → gộp giỏ tạm vào giỏ tài khoản; đăng xuất → giỏ trống mới trên máy.
  useEffect(() => {
    const previous = lastUserId.current
    lastUserId.current = userId
    if (previous === userId) return undefined
    let cancelled = false
    ;(async () => {
      try {
        if (!userId) resetCartSession()
        const cart = userId ? await cartApi.mergeIntoAccount() : await cartApi.get()
        if (!cancelled) applyCart(cart)
      } catch {
        if (!cancelled) applyCart({ items: [], totalItems: 0, totalAmount: 0 })
      }
    })()
    return () => {
      cancelled = true
    }
  }, [userId, applyCart])

  const addToCart = useCallback(
    async ({ product, variant, quantity = 1 }) => {
      const variantId = variant?.id
      if (!variantId) throw new Error('Thiếu quy cách sản phẩm')
      const alreadyInCart = items.some((row) => String(row.variant?.id) === String(variantId))
      setError('')
      try {
        const cart = await cartApi.addItem(variantId, quantity)
        applyCart(cart)
        return { cart, alreadyInCart }
      } catch (err) {
        setError(err?.message || 'Không thêm được vào giỏ')
        throw err
      }
    },
    [applyCart, items],
  )

  const updateQuantity = useCallback(
    async (key, quantity) => {
      const item = items.find((row) => row.key === key)
      if (!item) return
      setError('')
      try {
        if (quantity < 1) {
          const cart = await cartApi.removeItem(item.itemId)
          applyCart(cart)
          return
        }
        const cart = await cartApi.updateQty(item.itemId, quantity)
        applyCart(cart)
      } catch (err) {
        setError(err?.message || 'Không cập nhật được số lượng')
        throw err
      }
    },
    [applyCart, items],
  )

  const removeItem = useCallback(
    async (key) => {
      const item = items.find((row) => row.key === key)
      if (!item) return
      setError('')
      try {
        const cart = await cartApi.removeItem(item.itemId)
        applyCart(cart)
      } catch (err) {
        setError(err?.message || 'Không xóa được dòng giỏ')
        throw err
      }
    },
    [applyCart, items],
  )

  const clearCart = useCallback(async () => {
    setError('')
    try {
      const cart = await cartApi.clear()
      applyCart(cart)
    } catch (err) {
      setError(err?.message || 'Không xóa được giỏ hàng')
      throw err
    }
  }, [applyCart])

  const value = useMemo(
    () => ({
      items,
      totalItems,
      totalAmount,
      loading,
      error,
      refreshCart,
      addToCart,
      updateQuantity,
      removeItem,
      clearCart,
    }),
    [
      items,
      totalItems,
      totalAmount,
      loading,
      error,
      refreshCart,
      addToCart,
      updateQuantity,
      removeItem,
      clearCart,
    ],
  )

  return <CartContext.Provider value={value}>{children}</CartContext.Provider>
}

export function useCart() {
  const ctx = useContext(CartContext)
  if (!ctx) {
    throw new Error('useCart phải dùng bên trong CartProvider')
  }
  return ctx
}
