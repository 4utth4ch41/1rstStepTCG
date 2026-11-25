export interface Product {
  id: number;
  name: string;
  description: string | null;
  price: number;
  stock: number;
  active: boolean;
  imageUrls: string[];
}

export interface CreateProductInput {
  name: string;
  description: string;
  price: string;
  stock: number;
}

export interface ProductPage {
  content: Product[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface UpdateProductInput {
  name: string;
  description: string | null;
  price: number;
  stock: number;
}
