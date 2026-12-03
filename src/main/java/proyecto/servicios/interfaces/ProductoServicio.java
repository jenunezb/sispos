package proyecto.servicios.interfaces;
import java.util.List;


import org.springframework.web.multipart.MultipartFile;
import proyecto.dto.ProductoActualizarDTO;
import proyecto.dto.ProductoCrearDTO;
import proyecto.dto.ProductoDTO;
import proyecto.dto.SedeControlStockDTO;
import proyecto.entidades.Administrador;

public interface ProductoServicio {

    ProductoDTO crearProducto(ProductoCrearDTO dto);

    List<ProductoDTO> crearProductos(Long sedeId, List<ProductoCrearDTO> productos);

    void desactivarProducto(Long codigo);

    ProductoDTO actualizarProducto(ProductoActualizarDTO dto);

    ProductoDTO actualizarProducto(ProductoActualizarDTO dto, Administrador administrador);

    List<SedeControlStockDTO> listarSedesControlStock(Long codigo, Administrador administrador);

    ProductoDTO obtenerProductoPorCodigo(Long codigo);

    List<ProductoDTO> listarProductos(Long empresaNit, Long sedeId);

    int importarProductosCsv(MultipartFile archivo, Long empresaNit);

}
