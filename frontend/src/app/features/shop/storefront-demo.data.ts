import type { Product } from '../products/product.model';

// Presentation samples only: never sent to an API, cart or product-detail route.
export const STOREFRONT_DEMO_PRODUCTS: Product[] = [
  { id: -1, name: 'Vanguard Starter Deck', description: 'เด็คเริ่มต้นสำหรับไฟท์ครั้งแรกของคุณ', price: 350, stock: 12, active: true, imageUrls: [] },
  { id: -2, name: 'Vanguard Booster Pack', description: 'ตัวอย่างสินค้าแพ็กเสริมสำหรับจัดเด็ค', price: 120, stock: 24, active: true, imageUrls: [] },
  { id: -3, name: 'Card Sleeves', description: 'ซองใส่การ์ดสำหรับปกป้องเด็คโปรด', price: 180, stock: 8, active: true, imageUrls: [] },
  { id: -4, name: 'Deck Box', description: 'กล่องเก็บเด็คสำหรับพกไปเล่นด้วยกัน', price: 250, stock: 0, active: true, imageUrls: [] },
  { id: -5, name: 'Playmat', description: 'แผ่นรองเล่นการ์ดสำหรับไฟท์ครั้งต่อไป', price: 590, stock: 5, active: true, imageUrls: [] },
  { id: -6, name: 'Card Storage Box', description: 'กล่องจัดเก็บคอลเลกชันการ์ดของคุณ', price: 290, stock: 6, active: true, imageUrls: [] },
];
