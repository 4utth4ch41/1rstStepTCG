import { ChangeDetectorRef, Component, ElementRef, ViewChild, inject, output, type OnDestroy } from '@angular/core';
import { FormsModule, type NgForm } from '@angular/forms';
import { ProductService } from '../product.service';
import type { Product } from '../product.model';
import { ProductGalleryComponent } from '../product-gallery/product-gallery.component';

type ImagePreview = { file: File; preview: string };

@Component({
  selector: 'app-product-management',
  standalone: true,
  imports: [FormsModule, ProductGalleryComponent],
  templateUrl: './product-management.component.html',
  styleUrls: ['../product-form/product-form.component.css', './product-management.component.css'],
})
export class ProductManagementComponent implements OnDestroy {
  private service = inject(ProductService);
  private cdr = inject(ChangeDetectorRef);
  @ViewChild('modal', { static: true }) private modal!: ElementRef<HTMLDialogElement>;
  updated = output<Product>();
  product: Product | null = null;
  mode: 'edit' | 'images' = 'edit';
  opened = false;
  loading = false;
  saving = false;
  selecting = false;
  error = '';
  success = '';
  name = '';
  description = '';
  price = '';
  stock: number | null = 0;
  images: ImagePreview[] = [];
  private originalDetails = '';
  private previousOverflow = '';
  private generation = 0;
  private id = 0;
  private destroyed = false;

  async open(id: number, mode: 'edit' | 'images') {
    if (this.opened || this.destroyed) return;
    this.id = id;
    this.mode = mode;
    this.product = null;
    this.error = '';
    this.success = '';
    this.originalDetails = '';
    this.previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    this.opened = true;
    this.modal.nativeElement.showModal();
    await this.load();
  }

  async load() {
    const generation = ++this.generation;
    this.loading = true;
    this.error = '';
    this.cdr.markForCheck();
    try {
      const product = await this.service.getAdminProductById(this.id);
      if (generation !== this.generation) return;
      this.product = product;
      this.name = product.name;
      this.description = product.description ?? '';
      this.price = String(product.price);
      this.stock = product.stock;
      this.originalDetails = this.details();
    } catch (error) {
      if (generation === this.generation) this.error = this.message(error);
    } finally {
      if (generation === this.generation) {
        this.loading = false;
        this.cdr.markForCheck();
      }
    }
  }

  requestClose() {
    if (this.saving || this.selecting) return;
    const dirty = this.images.length > 0 || (this.mode === 'edit' && this.product && this.details() !== this.originalDetails);
    if (dirty && !window.confirm('มีข้อมูลที่ยังไม่ได้บันทึก ต้องการยกเลิกหรือไม่?')) return;
    this.generation++;
    this.clearImages();
    this.modal.nativeElement.close();
    this.opened = false;
    this.loading = false;
    document.body.style.overflow = this.previousOverflow;
  }

  cancel(event: Event) {
    event.preventDefault();
    this.requestClose();
  }

  async save(form: NgForm) {
    if (this.saving || !this.product) return;
    this.error = '';
    this.success = '';
    const price = Number(this.price);
    if (form.invalid || !this.name.trim() || this.name.length > 200 || this.description.length > 5000 ||
        !/^\d+(\.\d{1,2})?$/.test(this.price) || !Number.isFinite(price) || price > 9999999999.99 ||
        this.stock === null || !Number.isInteger(this.stock) || this.stock < 0 || this.stock > 2147483647) {
      form.control.markAllAsTouched();
      this.error = 'กรุณากรอกข้อมูลให้ถูกต้อง ราคาต้องอยู่ระหว่าง 0–9,999,999,999.99 บาท (ทศนิยมไม่เกิน 2 ตำแหน่ง) และสต็อกต้องเป็นจำนวนเต็ม 0–2,147,483,647';
      return;
    }
    this.saving = true;
    try {
      const product = await this.service.updateProduct(this.product.id, {
        name: this.name.trim(), description: this.description === '' ? null : this.description,
        price, stock: this.stock,
      });
      this.accept(product);
      this.name = product.name;
      this.description = product.description ?? '';
      this.price = String(product.price);
      this.stock = product.stock;
      this.originalDetails = this.details();
      form.control.markAsPristine();
      this.success = 'บันทึกข้อมูลสินค้าเรียบร้อยแล้ว';
    } catch (error) { this.error = this.message(error); }
    finally { this.saving = false; if (!this.destroyed) this.cdr.markForCheck(); }
  }

  async selectImages(event: Event) {
    const input = event.target as HTMLInputElement;
    const files = Array.from(input.files ?? []);
    input.value = '';
    if (this.saving || this.selecting || !this.product || !files.length) return;
    this.error = '';
    this.success = '';
    if (this.product.imageUrls.length + this.images.length + files.length > 5) {
      this.error = 'รูปเดิมและรูปใหม่รวมกันต้องไม่เกิน 5 รูป';
      return;
    }
    if (files.some(file => !['image/jpeg', 'image/png'].includes(file.type) || file.size === 0 || file.size > 5 * 1024 * 1024)) {
      this.error = 'เลือก JPEG/PNG ขนาดมากกว่า 0 และไม่เกิน 5 MB ต่อรูป';
      return;
    }
    this.selecting = true;
    try {
      for (const file of files) {
        const bitmap = await createImageBitmap(file);
        const pixels = bitmap.width * bitmap.height;
        bitmap.close();
        if (pixels > 20000000) throw new Error('รูปต้องมีความละเอียดไม่เกิน 20 ล้านพิกเซล');
      }
      if (this.destroyed) return;
      this.images = [...this.images, ...files.map(file => ({ file, preview: URL.createObjectURL(file) }))];
    } catch (error) {
      this.error = error instanceof Error && error.message.includes('20 ล้าน')
        ? error.message : 'อ่านรูปไม่ได้ กรุณาเลือกไฟล์ JPEG/PNG ที่ถูกต้อง';
    } finally { this.selecting = false; if (!this.destroyed) this.cdr.markForCheck(); }
  }

  removePreview(index: number) {
    if (this.saving || this.selecting) return;
    URL.revokeObjectURL(this.images[index].preview);
    this.images = this.images.filter((_, i) => i !== index);
  }

  async upload() {
    if (this.saving || this.selecting || !this.product || !this.images.length) return;
    this.saving = true;
    this.error = '';
    this.success = '';
    try {
      this.accept(await this.service.addProductImages(this.product.id, this.images.map(image => image.file)));
      this.clearImages();
      this.success = 'เพิ่มรูปสินค้าเรียบร้อยแล้ว';
    } catch (error) { this.error = this.message(error); }
    finally { this.saving = false; if (!this.destroyed) this.cdr.markForCheck(); }
  }

  async deleteImage(url: string) {
    if (this.saving || this.selecting || !this.product || !window.confirm('ลบรูปนี้ออกจากสินค้า? การลบมีผลทันที')) return;
    this.saving = true;
    this.error = '';
    this.success = '';
    try {
      this.accept(await this.service.removeProductImage(this.product.id, url));
      this.success = 'ลบรูปสินค้าเรียบร้อยแล้ว';
    } catch (error) { this.error = this.message(error); }
    finally { this.saving = false; if (!this.destroyed) this.cdr.markForCheck(); }
  }

  private accept(product: Product) {
    if (this.destroyed) return;
    this.product = product;
    this.updated.emit(product);
  }
  private details() { return JSON.stringify([this.name, this.description, this.price, this.stock]); }
  private message(error: unknown) { return error instanceof Error ? error.message : 'ดำเนินการไม่สำเร็จ กรุณาลองใหม่'; }
  private clearImages() {
    this.images.forEach(image => URL.revokeObjectURL(image.preview));
    this.images = [];
  }
  ngOnDestroy() {
    this.destroyed = true;
    this.generation++;
    this.clearImages();
    if (this.opened) {
      this.modal.nativeElement.close();
      document.body.style.overflow = this.previousOverflow;
    }
  }
}
