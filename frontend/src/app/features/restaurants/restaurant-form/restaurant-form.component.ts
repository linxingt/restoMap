import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { FormArray, FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RestaurantService } from '../../../core/services/restaurant-service';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Restaurant } from '../../../shared/models/restaurant';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';

@Component({
  selector: 'app-restaurant-form',
  imports: [ReactiveFormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './restaurant-form.component.html'
})
export class RestaurantFormComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly restaurantService = inject(RestaurantService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  restaurantForm!: FormGroup;
  restaurantId?: string;
  readonly editing = signal<boolean>(false);
  readonly isLoading = signal<boolean>(false);
  readonly activeDropdownIndex = signal<number | null>(null);
  readonly activeCuisineQuery = signal<string>('');

  private readonly availableCuisines = toSignal(
    this.restaurantService.getAllCuisineTypes(),
    { initialValue: [] as string[] }
  );

  readonly suggestions = computed<string[]>(() => {
    if (this.activeDropdownIndex() === null) {
      return [];
    }
    const search = this.activeCuisineQuery().toLowerCase();
    return this.availableCuisines().filter(c => c.toLowerCase().includes(search));
  });

  ngOnInit(): void {
    this.initForm();
    this.checkEditMode();
  }

  get restaurantsFormArray(): FormArray {
    return this.restaurantForm.get('restaurants') as FormArray;
  }

  public onBlur(): void {
    this.activeDropdownIndex.set(null);
  }

  public onCuisineInput(index: number): void {
    const control = this.restaurantsFormArray.at(index)?.get('cuisineTypes');
    const rawValue = String(control?.value ?? '');
    this.activeCuisineQuery.set(this.extractCurrentCuisineQuery(rawValue));
    this.activeDropdownIndex.set(index);
  }

  public onSelectSuggestion(suggestion: string, index: number): void {
    const control = this.restaurantsFormArray.at(index)?.get('cuisineTypes');
    if (!control) {
      return;
    }

    const currentText = String(control.value ?? '');
    const parts = currentText.split(',').map((p) => p.trim()).filter((p) => p.length > 0);
    const endsWithComma = currentText.trimEnd().endsWith(',');

    if (endsWithComma || parts.length === 0) {
      parts.push(suggestion);
    } else {
      parts[parts.length - 1] = suggestion;
    }

    const updatedValue = `${parts.join(', ')}, `;
    control.setValue(updatedValue);
    control.markAsDirty({ onlySelf: true });
    this.activeCuisineQuery.set('');
    this.activeDropdownIndex.set(null);
  }

  private extractCurrentCuisineQuery(rawValue: string): string {
    const parts = rawValue.split(',');
    return (parts[parts.length - 1] ?? '').trim();
  }

  createRestaurantFormGroup(restaurant?: Restaurant): FormGroup {
    const cuisines = restaurant?.cuisineTypes ? restaurant.cuisineTypes.join(', ') : '';

    return this.fb.group({
      name: [restaurant?.name || '', [Validators.required, Validators.minLength(2)]],
      address: [restaurant?.address || '', [Validators.required]],
      cuisineTypes: [cuisines, [Validators.required]],
    });
  }

  addRestaurantField(): void {
    this.restaurantsFormArray.push(this.createRestaurantFormGroup());
  }

  removeRestaurantField(index: number): void {
    if (this.restaurantsFormArray.length > 1) {
      this.restaurantsFormArray.removeAt(index);
    }
  }

  onSubmit(): void {
    if (this.restaurantForm.invalid) {
      this.restaurantForm.markAllAsTouched();
      return;
    }

    this.isLoading.set(true);
    const formsValue = this.restaurantsFormArray.value;

    const mappedRestaurants: Partial<Restaurant>[] = formsValue.map((val: { name: string, address: string, cuisineTypes: string }) => ({
      name: val.name,
      address: val.address,
      cuisineTypes: val.cuisineTypes ? val.cuisineTypes.split(',').map((c: string) => c.trim().toLowerCase()).filter((c: string) => c) : [],
    }));

    if (this.editing() && this.restaurantId) {
      this.restaurantService.updateRestaurant(this.restaurantId, mappedRestaurants[0]).subscribe({
        next: () => {
          this.isLoading.set(false);
          this.router.navigate(['']);
        },
        error: (err) => {
          console.error('Erreur de modification', err);
          this.isLoading.set(false);
        }
      });
    } else if (mappedRestaurants.length === 1) {
      this.restaurantService.createRestaurant(mappedRestaurants[0]).subscribe({
        next: () => {
          this.isLoading.set(false);
          this.router.navigate(['']);
        },
        error: (err) => {
          console.error('Erreur de création simple', err);
          this.isLoading.set(false);
        }
      });
    } else {
      this.restaurantService.createManyRestaurants(mappedRestaurants).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.isLoading.set(false);
          this.router.navigate(['']);
        },
        error: (err) => {
          console.error('Erreur de création multiple', err);
          this.isLoading.set(false);
        }
      });
    }
  }

  private initForm(): void {
    this.restaurantForm = this.fb.group({
      restaurants: this.fb.array([this.createRestaurantFormGroup()])
    });
  }

  private checkEditMode(): void {
    const idParam = this.route.snapshot.paramMap.get('id');
    if (idParam) {
      this.editing.set(true);
      this.restaurantId = idParam;
      this.loadRestaurant(this.restaurantId);
    }
  }

  private loadRestaurant(id: string): void {
    this.isLoading.set(true);
    this.restaurantService.getRestaurantById(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (restaurant) => {
        this.restaurantsFormArray.clear();
        this.restaurantsFormArray.push(this.createRestaurantFormGroup(restaurant));
        this.isLoading.set(false);
      },
      error: (err) => {
        console.error('Erreur lors du chargement du restaurant', err);
        this.isLoading.set(false);
      }
    });
  }
}
