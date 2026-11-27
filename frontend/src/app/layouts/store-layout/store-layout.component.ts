import { ChangeDetectorRef, Component, inject } from '@angular/core';
import { ActivatedRoute, Router, RouterOutlet } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { map } from 'rxjs';
import { Auth } from '../../core/auth/auth.service';
import { StoreHeaderComponent } from './store-header.component';
import { StoreFooterComponent } from './store-footer.component';

@Component({
  selector: 'app-store-layout',
  standalone: true,
  imports: [RouterOutlet, StoreHeaderComponent, StoreFooterComponent],
  templateUrl: './store-layout.component.html',
})
export class StoreLayoutComponent {
  auth = inject(Auth);
  readonly keyword = toSignal(inject(ActivatedRoute).queryParamMap.pipe(map(params => params.get('keyword') || '')), { initialValue: '' });
  private router = inject(Router);
  private cdr = inject(ChangeDetectorRef);
  error = '';
  busy = false;

  async logout() {
    if (this.busy) return;
    this.error = '';
    this.busy = true;
    try {
      await this.auth.post('/auth/logout');
      this.auth.user.set(null);
      await this.router.navigateByUrl('/login');
    } catch {
      this.error = 'ออกจากระบบไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      this.busy = false;
      this.cdr.markForCheck();
    }
  }
}
