
import { Component, inject, OnInit, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';

import {
  CartService,
  type CartResponse
} from '../cart.service';

@Component({
  selector: 'app-cart',
  standalone: true,
  imports: [DecimalPipe, RouterLink],
  templateUrl: './cart.html',
  styleUrl: './cart.css',
})
export class Cart implements OnInit {

  private readonly cartService = inject(CartService);

  cart = signal<CartResponse | null>(null);
  loading = signal(false);
  error = signal('');

  ngOnInit(): void {
    void this.loadCart();
  }

  async loadCart(): Promise<void> {
    this.loading.set(true);
    this.error.set('');

    try {
      const result = await this.cartService.getCart();
      this.cart.set(result);
    } catch {
      this.error.set('ไม่สามารถโหลดข้อมูลตะกร้าได้');
    } finally {
      this.loading.set(false);
    }
  }
}
