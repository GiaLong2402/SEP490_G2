import { useEffect, useMemo, useRef, useState } from 'react';
import { ImagePlus, Trash2 } from 'lucide-react';
import { useAction } from '@/shared/api/useAction';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, Field, IconButton, Input, Modal, Select, Textarea, useToast } from '@/shared/ui';
import { productsApi } from '../api';
import { CategoryTreePicker } from './CategoryFilterMenu';
import { useCategories } from '../hooks';
import type { CategoryListItem } from '../types';

const empty = { code: '', name: '', description: '', imageUrl: '', parentId: '', sortOrder: '0', isActive: true };

/** "Chả hải sản" -> "cha-hai-san", cùng kiểu với mã trong seed.sql. */
const toCode = (name: string) =>
  name.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[đĐ]/g, 'd').toLowerCase().trim().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');

/** Thứ tự mặc định = max trong cùng nhóm loại cha + 1. */
function nextSortOrder(categories: CategoryListItem[], parentId: number | null, excludeId?: number) {
  const siblings = categories.filter(
    (c) => (parentId === null ? c.parentId === null : c.parentId === parentId) && c.id !== excludeId,
  );
  return String(siblings.reduce((max, c) => Math.max(max, c.sortOrder), 0) + 1);
}

export function CategoryFormModal({
  open,
  category,
  onClose,
  onSaved,
}: {
  open: boolean;
  category?: CategoryListItem;
  onClose: () => void;
  onSaved?: (saved: CategoryListItem) => void;
}) {
  const categories = useCategories().data ?? [];
  const toast = useToast();
  const imageInputRef = useRef<HTMLInputElement>(null);
  const [form, setForm] = useState(empty);
  const [codeEdited, setCodeEdited] = useState(false);
  const [touched, setTouched] = useState(false);
  const [uploadingImage, setUploadingImage] = useState(false);

  useEffect(() => {
    if (!open) return;
    setTouched(false);
    setUploadingImage(false);
    setCodeEdited(!!category);
    setForm(
      category
        ? {
            code: category.code,
            name: category.name,
            description: category.description ?? '',
            imageUrl: category.imageUrl ?? '',
            parentId: category.parentId ? String(category.parentId) : '',
            sortOrder: String(category.sortOrder),
            isActive: category.isActive,
          }
        : { ...empty, sortOrder: nextSortOrder(categories, null) },
    );
    // Chỉ khởi tạo form lúc mở; danh sách làm mới sau đó không được ghi đè nội dung đang nhập.
  }, [open, category]); // eslint-disable-line react-hooks/exhaustive-deps

  // Không cho chọn chính nó hoặc loại con của nó làm loại cha.
  const parentOptions = useMemo(() => {
    const blocked = new Set<number>(category ? [category.id] : []);
    for (let grew = true; grew; ) {
      grew = false;
      categories.forEach((c) => {
        if (c.parentId !== null && blocked.has(c.parentId) && !blocked.has(c.id)) {
          blocked.add(c.id);
          grew = true;
        }
      });
    }
    return categories.filter((c) => !blocked.has(c.id));
  }, [categories, category]);

  const isParentCategory = !form.parentId;
  const errors = {
    name: !form.name.trim() ? 'Vui lòng nhập tên loại' : undefined,
    code: !form.code.trim() ? 'Vui lòng nhập mã loại' : undefined,
  };

  const save = useAction(
    (body: {
      code: string;
      name: string;
      description: string | null;
      imageUrl: string | null;
      parentId: number | null;
      sortOrder: number;
      isActive: boolean;
    }) => (category ? productsApi.updateCategory(category.id, body) : productsApi.createCategory(body)),
    {
      success: (saved) => `Đã lưu loại ${saved.name}`,
      onDone: (saved) => {
        onClose();
        onSaved?.(saved);
      },
    },
  );

  async function handleImageFile(file: File | undefined) {
    if (!file) return;
    setUploadingImage(true);
    try {
      const uploaded = await uploadImageToCloudinary(file, { folder: 'categories' });
      setForm((f) => ({ ...f, imageUrl: uploaded.secureUrl }));
    } catch (err) {
      toast.error(err);
    } finally {
      setUploadingImage(false);
      if (imageInputRef.current) imageInputRef.current.value = '';
    }
  }

  return (
    <Modal
      open={open}
      title={category ? `Sửa loại ${category.name}` : 'Thêm loại sản phẩm'}
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (errors.name || errors.code || uploadingImage) return;
        // Build body at submit time so isActive matches what the user just chose.
        save.mutate({
          code: form.code.trim(),
          name: form.name.trim(),
          description: form.description.trim() || null,
          // Chỉ loại cha dùng ảnh Home; loại con luôn xóa imageUrl.
          imageUrl: isParentCategory ? form.imageUrl.trim() || null : null,
          parentId: form.parentId ? Number(form.parentId) : null,
          sortOrder: Number(form.sortOrder),
          isActive: form.isActive,
        });
      }}
      footer={
        <>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" loading={save.isPending} disabled={uploadingImage}>
            Lưu
          </Button>
        </>
      }
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Tên loại" required error={touched ? errors.name : undefined}>
          <Input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value, code: codeEdited ? form.code : toCode(e.target.value) })} />
        </Field>
        <Field label="Mã loại" required error={touched ? errors.code : undefined}>
          <Input value={form.code} onChange={(e) => { setCodeEdited(true); setForm({ ...form, code: e.target.value }); }} />
        </Field>
        <Field label="Loại cha">
          <CategoryTreePicker
            categories={parentOptions}
            value={form.parentId}
            onChange={(parentId) => {
              setForm({
                ...form,
                parentId,
                // Loại con không dùng ảnh danh mục.
                imageUrl: parentId ? '' : form.imageUrl,
                // Thêm mới: đổi loại cha thì gợi lại thứ tự cuối nhóm mới (ẩn trên UI).
                sortOrder: category ? form.sortOrder : nextSortOrder(categories, parentId ? Number(parentId) : null),
              });
            }}
            emptyLabel="Không có"
            formatTrigger={(name) => name ?? 'Không có'}
            allowPickParent
            ariaLabel="Loại cha"
          />
        </Field>
        <Field
          label="Trạng thái"
          hint={
            category && !form.isActive && category.productCount > 0
              ? `${category.productCount} sản phẩm vẫn giữ loại này, nhưng loại sẽ không còn trong ô chọn khi tạo sản phẩm mới.`
              : undefined
          }
        >
          <Select
            value={form.isActive ? 'true' : 'false'}
            onChange={(e) => setForm({ ...form, isActive: e.target.value === 'true' })}
          >
            <option value="true">Đang dùng</option>
            <option value="false">Ngừng dùng</option>
          </Select>
        </Field>
        <Field label="Mô tả" className="sm:col-span-2">
          <Textarea value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} />
        </Field>
        {isParentCategory ? (
          <div className="sm:col-span-2">
            <div className="mb-1 text-small font-medium text-ink-muted">Ảnh danh mục</div>
            <p className="mb-2 text-small text-ink-faint">Hiện ở Home (Bạn đang tìm món gì?)</p>
            <div className="flex flex-wrap items-end gap-3">
              {form.imageUrl.trim() ? (
                <div className="relative h-24 w-24 shrink-0 overflow-hidden rounded-md border border-line">
                  <img src={form.imageUrl.trim()} alt="" className="h-full w-full object-cover" />
                  <IconButton
                    label="Xóa ảnh danh mục"
                    className="absolute right-1 top-1 h-7 w-7 rounded-full bg-card/95 text-ink shadow-sm"
                    onClick={() => setForm({ ...form, imageUrl: '' })}
                    disabled={uploadingImage}
                  >
                    <Trash2 size={13} />
                  </IconButton>
                </div>
              ) : (
                <div className="flex h-24 w-24 shrink-0 items-center justify-center rounded-md border border-dashed border-line bg-rowalt text-ink-muted">
                  <ImagePlus size={22} aria-hidden />
                </div>
              )}
              <input
                ref={imageInputRef}
                type="file"
                accept="image/*"
                className="hidden"
                onChange={(e) => void handleImageFile(e.target.files?.[0])}
              />
              <Button
                type="button"
                icon={<ImagePlus size={15} />}
                loading={uploadingImage}
                onClick={() => imageInputRef.current?.click()}
              >
                Tải ảnh lên
              </Button>
            </div>
          </div>
        ) : null}
      </div>
    </Modal>
  );
}
