import { DisplayItem } from "@/components/display-item";
import { RelatedObjectCategory } from "@/generated/raid";
import { useMapping } from "@/mapping";
import { Grid } from "@mui/material";
import { memo, useMemo } from "react";

const RelatedObjectCategoryItemView = memo(
  ({
    relatedObjectCategory,
  }: {
    relatedObjectCategory: RelatedObjectCategory;
  }) => {
    const { generalMap } = useMapping();

    const relatedObjectCategoryMappedValue = useMemo(
      () => generalMap.get(String(relatedObjectCategory.id)) ?? "",
      [generalMap, relatedObjectCategory.id]
    );
    return (
      <Grid container spacing={2}>
        <DisplayItem
          label="Category"
          value={relatedObjectCategoryMappedValue}
          width={6}
        />
      </Grid>
    );
  }
);

RelatedObjectCategoryItemView.displayName = "RelatedObjectCategoryItemView";
export { RelatedObjectCategoryItemView };
